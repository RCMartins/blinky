package blinky.run

import blinky.internal.MutantFile
import blinky.run.Instruction._
import blinky.run.Setup.defaultEnvArgs
import blinky.run.Utils._
import blinky.run.config.OptionsConfig
import os.Path
import zio.{ExitCode, ZIO, ZLayer}
import zio.json.DecoderOps

import scala.util.Random

class RunMutations(
    runner: MutationsRunner,
    prettyDiff: PrettyDiff
) {

  def run(
      projectPath: Path,
      mutantsOutputFile: String,
      options: OptionsConfig,
  ): Instruction[ExitCode] =
    run(projectPath, mutantsOutputFile, options, None)

  private[run] def run(
      projectPath: Path,
      mutantsOutputFile: String,
      options: OptionsConfig,
      report: Option[ReportContext],
  ): Instruction[ExitCode] =
    readFile(Path(mutantsOutputFile)).flatMap {
      case Left(error) =>
        printErrorLine(s"Blinky failed to load mutants file $mutantsOutputFile: $error")
          .map(_ => ExitCode.failure)
      case Right(data) =>
        RunMutations.parseManifest(data) match {
          case Left(error) =>
            printErrorLine(s"Invalid mutants file $mutantsOutputFile: $error").map(_ =>
              ExitCode.failure
            )
          case Right(allMutants) => runManifest(projectPath, allMutants, options, report)
        }
    }

  private[run] def runManifest(
      projectPath: Path,
      allMutants: List[MutantFile],
      options: OptionsConfig,
      report: Option[ReportContext]
  ): Instruction[ExitCode] = {
    val plan =
      if (report.nonEmpty || options.multiRun != (1, 1)) ShardReport.plan(projectPath, allMutants)
      else Nil
    val selected =
      if (report.isEmpty && options.multiRun == (1, 1)) allMutants
      else ShardReport.select(plan, options.multiRun).map(_.mutant)
    val fileCount = selected.map(_.fileName).distinct.size
    val policy =
      if (report.nonEmpty && options.multiRun._2 > 1)
        options.copy(failOnMinimum = false)
      else options

    def writeReport(results: Seq[MutantAttempt], elapsed: Long): Instruction[Boolean] =
      report.fold[Instruction[Boolean]](succeed(true)) { context =>
        ShardReport.write(context, plan, options, results, elapsed)
      }

    printLine(s"${selected.size} mutants found in $fileCount scala files.").flatMap { _ =>
      if (selected.nonEmpty)
        initializeRunMutations(projectPath, policy, selected, writeReport)
      else
        writeReport(Nil, 0).flatMap {
          case false                                              => succeed(ExitCode.failure)
          case true if allMutants.isEmpty && policy.failOnMinimum =>
            printErrorLine("Cannot evaluate the mutation score without mutants.")
              .map(_ => ExitCode.failure)
          case true =>
            printLine("No mutants selected for this run.").map(_ => ExitCode.success)
        }
    }
  }

  private def initializeRunMutations(
      projectPath: Path,
      options: OptionsConfig,
      mutationReport: Seq[MutantFile],
      writeReport: (Seq[MutantAttempt], Long) => Instruction[Boolean],
  ): Instruction[ExitCode] =
    runner.initializeRunner(projectPath).flatMap {
      case Left(error) =>
        printErrorLine(error.toString) *>
          printErrorLine("There were errors while initializing blinky!")
            .map(_ => ExitCode.failure)
      case Right(_) =>
        runInitialCompile(
          projectPath,
          options,
          mutationReport,
          writeReport,
        )
    }

  private def runInitialCompile(
      projectPath: Path,
      options: OptionsConfig,
      mutationReport: Seq[MutantFile],
      writeReport: (Seq[MutantAttempt], Long) => Instruction[Boolean],
  ): Instruction[ExitCode] =
    for {
      _ <- printLine("Running tests with original config")
      compileResult <- runner.initialCompile(projectPath, options.compileCommand)
      res <- compileResult match {
        case Left(error) =>
          val newIssueLink = "https://github.com/RCMartins/blinky/issues/new"
          printErrorLine(error.toString) *>
            printErrorLine(
              s"""There are compile errors after applying the Blinky rule.
                 |This could be because Blinky is not configured correctly.
                 |Make sure compileCommand is set.
                 |If you think it's due to a bug in Blinky please to report in:
                 |$newIssueLink""".stripMargin
            ).map(_ => ExitCode.failure)
        case Right(_) =>
          runInitialTests(projectPath, options, mutationReport, writeReport)
      }
    } yield res

  private def runInitialTests(
      projectPath: Path,
      options: OptionsConfig,
      mutationReport: Seq[MutantFile],
      writeReport: (Seq[MutantAttempt], Long) => Instruction[Boolean],
  ): Instruction[ExitCode] =
    for {
      originalTestInitialTime <- succeed(System.currentTimeMillis())
      vanillaTestResult <- runner.vanillaTestRun(projectPath, options.testCommand)
      res <- vanillaTestResult match {
        case Left(error) =>
          printErrorLine(
            s"""Tests failed. No mutations will run until this is fixed.
               |This could be because Blinky is not configured correctly.
               |Make sure testCommand is set.
               |
               |$error
               |""".stripMargin
          ).map(_ => ExitCode.failure)
        case Right(result) =>
          for {
            _ <- printLine(green("Original tests passed..."))
            _ <- when(options.verbose)(printLine(result))
            originalTestTime = System.currentTimeMillis() - originalTestInitialTime
            _ <- when(options.verbose)(printLine(green("time: " + originalTestTime)))
            res <-
              if (options.dryRun)
                printLine(
                  s"""
                     |${green("In dryRun mode. Everything worked correctly.")}
                     |If you want to run it again with mutations active use --dryRun=false
                     |""".stripMargin
                ).map(_ => ExitCode.success)
              else
                runMutationsSetup(
                  projectPath,
                  options,
                  originalTestTime,
                  mutationReport,
                  writeReport,
                )
          } yield res
      }
    } yield res

  private def runMutationsSetup(
      projectPath: Path,
      options: OptionsConfig,
      originalTestTime: Long,
      mutationReport: Seq[MutantFile],
      writeReport: (Seq[MutantAttempt], Long) => Instruction[Boolean]
  ): Instruction[ExitCode] =
    for {
      _ <- printLine(
        s"Running the same tests on mutated code (maximum of ${options.maxRunningTime})"
      )
      numberOfMutants: Int = mutationReport.size
      mutationsToTest: Seq[MutantFile] =
        if (
          !options.testInOrder &&
          (options.reportFile.nonEmpty ||
            originalTestTime * numberOfMutants >= options.maxRunningTime.toMillis)
        )
          new Random(options.seed).shuffle(mutationReport)
        else
          mutationReport
      initialTime = System.nanoTime()
      results <- runMutations(projectPath, options, originalTestTime, mutationsToTest, initialTime)
      totalTime = java.util.concurrent.TimeUnit.NANOSECONDS
        .toMillis(System.nanoTime() - initialTime)
      written <- writeReport(results, totalTime)
      result <- ConsoleReporter.reportMutationResult(
        results.map(attempt => attempt.id -> attempt.result),
        totalTime,
        numberOfMutants,
        options
      )
    } yield
      if (result && written)
        ExitCode.success
      else
        ExitCode.failure

  private def runMutations(
      projectPath: Path,
      options: OptionsConfig,
      originalTestTime: Long,
      initialMutants: Seq[MutantFile],
      initialTime: Long
  ): Instruction[List[MutantAttempt]] = {
    def loop(mutants: Seq[MutantFile], index: Int): Instruction[List[MutantAttempt]] = {
      val elapsed =
        java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - initialTime)
      val remaining = options.maxRunningTime.toMillis - elapsed
      if (index >= mutants.size)
        succeed(Nil)
      else if (remaining <= 0)
        printLine(
          s"Timed out - maximum of ${options.maxRunningTime} " +
            s"(this can be changed with --maxRunningTime parameter)"
        ).map(_ => Nil)
      else
        for {
          mutantResult <- runMutant(
            projectPath,
            options,
            originalTestTime,
            mutants(index),
            remaining
          )
          recovered <- mutantResult.result match {
            case RunResult.Timeout =>
              runner.recoverAfterTimeout(projectPath).map {
                case Right(())   => mutantResult
                case Left(error) => mutantResult.copy(result = RunResult.RunnerError(error))
              }
            case _ => succeed(mutantResult)
          }
          result <- recovered.result match {
            case RunResult.RunnerError(error) =>
              printErrorLine(s"Mutation run stopped after a runner error: $error").map(_ => Nil)
            case _ => loop(mutants, index + 1)
          }
        } yield recovered :: result
    }

    loop(initialMutants, index = 0)
  }

  private def runMutant(
      projectPath: Path,
      options: OptionsConfig,
      originalTestTime: Long,
      mutant: MutantFile,
      remaining: Long
  ): Instruction[MutantAttempt] = {
    val id = mutant.id
    val time = System.nanoTime()

    for {
      testResult <- runMutantCommandLine(
        runner,
        projectPath,
        options,
        originalTestTime,
        mutant,
        remaining
      )
      _ <- testResult match {
        case RunResult.MutantSurvived =>
          printLine(red(s"Mutant #$id was not killed!")) *>
            when(!options.verbose)(
              printLine(
                prettyDiff.prettyDiff(
                  mutant.diff,
                  mutant.fileName,
                  projectPath.toString,
                  color = true
                )
              )
            )
        case RunResult.MutantKilled =>
          printLine(green(s"Mutant #$id was killed."))
        case RunResult.Timeout =>
          printLine(s"Mutant #$id timed out.")
        case RunResult.RunnerError(cause) =>
          printErrorLine(s"Test runner failed for mutant #$id: $cause")
      }
      duration = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - time)
      _ <-
        when(options.verbose)(
          printLine(s"time: $duration") *>
            printLine("-" * 40)
        )
    } yield MutantAttempt(id, testResult, duration)
  }

  private def runMutantCommandLine(
      runner: MutationsRunner,
      projectPath: Path,
      options: OptionsConfig,
      originalTestTime: Long,
      mutant: MutantFile,
      remaining: Long,
  ): Instruction[RunResult] = {
    val prints: Instruction[Unit] =
      when(options.verbose)(
        for {
          _ <- printLine(
            s"> [BLINKY_MUTATION_${mutant.id}=1] " +
              s"""bash -c "${runner.fullTestCommand(options.testCommand)}""""
          )
          _ <- printLine(
            prettyDiff.prettyDiff(mutant.diff, mutant.fileName, projectPath.toString, color = true)
          )
          _ <- printLine("--v--" * 5)
        } yield ()
      )

    val runResult: Instruction[Either[Throwable, TimeoutResult]] =
      prints *>
        runBashTimeout(
          runner.fullTestCommand(options.testCommand),
          envArgs = defaultEnvArgs + (s"BLINKY_MUTATION_${mutant.id}" -> "1"),
          timeout = math
            .min(
              remaining,
              (originalTestTime * options.timeoutFactor + options.timeout.toMillis).toLong
            )
            .max(0L),
          path = projectPath
        )

    runResult.map(RunMutations.classifyResult(runner, _))
  }

}

object RunMutations {

  private[run] def classifyResult(
      runner: MutationsRunner,
      result: Either[Throwable, TimeoutResult]
  ): RunResult =
    result match {
      case Right(TimeoutResult.Ok)      => RunResult.MutantSurvived
      case Right(TimeoutResult.Timeout) => RunResult.Timeout
      case Left(os.SubprocessException(command)) if runner.isTestFailure(command) =>
        RunResult.MutantKilled
      case Left(error) => RunResult.RunnerError(error)
    }

  private[run] def parseManifest(data: String): Either[String, List[MutantFile]] =
    data.linesIterator.zipWithIndex
      .filterNot(_._1.trim.isEmpty)
      .foldLeft[Either[String, List[MutantFile]]](Right(Nil)) { case (result, (line, index)) =>
        result.flatMap { mutants =>
          line
            .fromJson[MutantFile]
            .left
            .map(error => s"line ${index + 1}: $error")
            .map(_ :: mutants)
        }
      }
      .map(_.reverse)

  def live: ZLayer[MutationsRunner with PrettyDiff, Nothing, RunMutations] =
    ZLayer(
      for {
        runner <- ZIO.service[MutationsRunner]
        prettyDiff <- ZIO.service[PrettyDiff]
      } yield new RunMutations(runner, prettyDiff)
    )

}
