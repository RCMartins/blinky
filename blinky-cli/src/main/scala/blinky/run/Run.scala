package blinky.run

import better.files.File
import blinky.BuildInfo
import blinky.run.Instruction._
import blinky.run.config.{FileFilter, MutationsConfigValidated, SimpleBlinkyConfig}
import blinky.run.modules.CliModule
import blinky.v0.BlinkyConfig
import os.{Path, RelPath}
import zio.{ExitCode, ZIO, ZLayer}

import scala.util.Try

class Run(runMutations: RunMutations, pwd: File) {

  private val ruleName = "Blinky"
  private val mutantsOutputFileName = "blinky.mutants"
  private val defaultBlinkyConfFileName = ".scalafix.conf"

  def run(config: MutationsConfigValidated): Instruction[ExitCode] = {
    val originalProjectRoot = Path(pwd.path.toAbsolutePath)
    val originalProjectRelPath =
      Try(Path(config.projectPath.pathAsString).relativeTo(originalProjectRoot))
        .getOrElse(RelPath(config.projectPath.pathAsString))
    val originalProjectPath = originalProjectRoot / originalProjectRelPath
    makeTemporaryFolder.flatMap {
      case Left(error) =>
        printErrorLine(
          s"""Error creating temporary folder:
             |$error
             |""".stripMargin
        ).map(_ => ExitCode.failure)
      case Right(cloneProjectTempFolder) =>
        for {
          _ <-
            when(config.options.verbose)(
              printLine(s"Temporary project folder: $cloneProjectTempFolder")
            )
          runResult <-
            runResultEither(
              "git",
              Seq("rev-parse", "--show-toplevel"),
              path = originalProjectRoot
            ).flatMap {
              case Left(commandError) =>
                ConsoleReporter.gitFailure(commandError)
              case Right(gitRevParse) =>
                val gitFolder: Path = Path(gitRevParse)
                val cloneProjectBaseFolder: Path = cloneProjectTempFolder / gitFolder.baseName
                val projectRealRelPath: RelPath = originalProjectPath.relativeTo(gitFolder)
                val projectRealPath: Path = cloneProjectBaseFolder / projectRealRelPath

                def runWithReport(report: Option[ReportContext]): Instruction[ExitCode] =
                  runGitProject(
                    config,
                    gitFolder,
                    originalProjectPath,
                    cloneProjectTempFolder,
                    cloneProjectBaseFolder,
                    projectRealPath,
                    report
                  )

                config.options.reportFile match {
                  case None       => runWithReport(None)
                  case Some(file) =>
                    requireSuccess(
                      "read the Git revision",
                      runResultEither("git", Seq("rev-parse", "HEAD"), path = gitFolder)
                    ) { revision =>
                      val options = config.options.copy(multiRun = (1, 1), reportFile = None)
                      val settings = options.productElementNames
                        .zip(options.productIterator.map(_.toString))
                        .toMap -- Set("multiRun", "reportFile")
                      val configuration = settings ++ Map(
                        "projectPath" -> projectRealRelPath.toString,
                        "filesToMutate" -> config.filesToMutate.toString,
                        "filesToExclude" -> config.filesToExclude,
                        "enabledMutators" -> config.mutators.enabled.mutations
                          .map(_.name)
                          .sorted
                          .mkString(","),
                        "disabledMutators" -> config.mutators.disabled.mutations
                          .map(_.name)
                          .sorted
                          .mkString(",")
                      )
                      runWithReport(
                        Some(
                          ReportContext(revision, configuration, Path(file, originalProjectRoot))
                        )
                      )
                    }
                }
            }
        } yield runResult
    }
  }

  private def runGitProject(
      config: MutationsConfigValidated,
      gitFolder: Path,
      originalProjectPath: Path,
      cloneProjectTempFolder: Path,
      cloneProjectBaseFolder: Path,
      projectRealPath: Path,
      report: Option[ReportContext]
  ): Instruction[ExitCode] =
    requireSuccess("create the project directory", makeDirectory(cloneProjectBaseFolder)) { _ =>
      for {
        filesToMutateEither <- {
          if (config.options.onlyMutateDiff)
            runResultEither("git", GitPaths.mergeBase(config.options.mainBranch), path = gitFolder)
              .flatMap {
                case Left(commandError) =>
                  ConsoleReporter.gitFailure(commandError).map(Left(_))
                case Right(mergeBase) =>
                  runResultEither("git", GitPaths.changedFiles(mergeBase), path = gitFolder)
                    .flatMap {
                      case Left(commandError) =>
                        ConsoleReporter.gitFailure(commandError).map(Left(_))
                      case Right(output) =>
                        val base = GitPaths.mutationCandidates(
                          output,
                          cloneProjectBaseFolder,
                          projectRealPath
                        )

                        if (base.isEmpty)
                          succeed(Right(("", base)))
                        else
                          for {
                            copyResult <- copyFilesToTempFolder(
                              originalProjectPath = originalProjectPath,
                              projectRealPath = projectRealPath,
                              copyGitFolder = config.options.copyGitFolder,
                            )
                            result <- optimiseFilesToMutate(
                              base,
                              copyResult,
                              projectRealPath,
                              config.filesToMutate
                            )
                          } yield result
                    }
              }
          else
            copyFilesToTempFolder(
              originalProjectPath = originalProjectPath,
              projectRealPath = projectRealPath,
              copyGitFolder = config.options.copyGitFolder,
            ).flatMap {
              case Left(exitCode) => succeed(Left(exitCode))
              case Right(())      =>
                processFilesToMutate(projectRealPath, config.filesToMutate).map(
                  _.map((_, Seq("all")))
                )
            }
        }

        runResult <- filesToMutateEither match {
          case Left(exitCode) =>
            succeed(exitCode)
          case Right((_, Seq())) =>
            ConsoleReporter.filesToMutateIsEmpty.flatMap { _ =>
              if (report.isEmpty) succeed(ExitCode.success)
              else runMutations.runManifest(projectRealPath, Nil, config.options, report)
            }
          case Right((filesToMutateStr, filesToMutateSeq)) =>
            requireSuccess("set up Coursier", Setup.setupCoursier(projectRealPath)) { coursier =>
              requireSuccess(
                "compile with SemanticDB enabled",
                Setup.sbtCompileWithSemanticDB(projectRealPath)
              ) { _ =>
                applyMutationRule(
                  config,
                  coursier,
                  projectRealPath,
                  cloneProjectTempFolder,
                  filesToMutateStr,
                  filesToMutateSeq,
                  report
                )
              }
            }
        }
      } yield runResult
    }

  private def applyMutationRule(
      config: MutationsConfigValidated,
      coursier: String,
      projectPath: Path,
      tempDirectory: Path,
      sourcePath: String,
      selectedFiles: Seq[String],
      report: Option[ReportContext]
  ): Instruction[ExitCode] = {
    val blinkyConfig = BlinkyConfig(
      mutantsOutputFile = (tempDirectory / mutantsOutputFileName).toString,
      filesToMutate = selectedFiles,
      specificMutants = config.options.mutant,
      enabledMutators = config.mutators.enabled,
      disabledMutators = config.mutators.disabled
    )
    val encodedConfig = SimpleBlinkyConfig.blinkyConfigEncoder.write(blinkyConfig).show.trim
    val scalafixConfig = tempDirectory / defaultBlinkyConfFileName

    requireSuccess(
      "write the Scalafix configuration",
      writeFile(scalafixConfig, s"rules = $ruleName\nBlinky $encodedConfig")
    ) { _ =>
      val fetchRule = runResultEither(
        coursier,
        Seq(
          "fetch",
          s"com.github.rcmartins:${ruleName.toLowerCase}_${BuildInfo.scalaMinorVersion}:${BuildInfo.version}",
          "-p"
        ),
        Map(
          "COURSIER_REPOSITORIES" -> ("ivy2Local|https://repo.maven.apache.org/maven2|" +
            "https://central.sonatype.com/repository/maven-snapshots/")
        ),
        path = projectPath
      )
      requireSuccess("fetch the Blinky rule", fetchRule) { toolPath =>
        val params = Seq(
          "launch",
          "scalafix",
          "--",
          if (config.options.verbose) "--verbose" else "",
          if (config.filesToExclude.nonEmpty) s"--exclude=${config.filesToExclude}" else "",
          s"--tool-classpath=$toolPath",
          s"--files=$sourcePath",
          s"--config=$scalafixConfig",
          "--auto-classpath=target"
        ).filter(_.nonEmpty)
        requireSuccess(
          "apply the Scalafix mutation rule",
          runStream(coursier, params, path = projectPath)
        ) { _ =>
          runMutations.run(projectPath, blinkyConfig.mutantsOutputFile, config.options, report)
        }
      }
    }
  }

  private[run] def requireSuccess[A](
      stage: String,
      instruction: Instruction[Either[Throwable, A]]
  )(next: A => Instruction[ExitCode]): Instruction[ExitCode] =
    instruction.flatMap {
      case Left(error) =>
        printErrorLine(s"Blinky could not $stage: $error").map(_ => ExitCode.failure)
      case Right(value) => next(value)
    }

  private[run] def processFilesToMutate(
      projectRealPath: Path,
      filesToMutate: FileFilter
  ): Instruction[Either[ExitCode, String]] =
    filesToMutate match {
      case FileFilter.SingleFileOrFolder(fileOrFolder) =>
        succeed(Right(fileOrFolder.toString))
      case FileFilter.FileName(fileName) =>
        lsFiles(projectRealPath).flatMap {
          case Left(throwable) =>
            printErrorLine(
              s"""Failed to list files in $projectRealPath
                 |$throwable
                 |""".stripMargin
            ).map(_ => Left(ExitCode.failure))
          case Right(files) =>
            filterFiles(files, fileName)
        }
    }

  private[run] def optimiseFilesToMutate(
      base: Seq[String],
      copyResult: Either[ExitCode, Unit],
      projectRealPath: Path,
      filesToMutate: FileFilter
  ): Instruction[Either[ExitCode, (String, Seq[String])]] =
    copyResult match {
      case Left(result) =>
        succeed(Left(result))
      case Right(_) => // This part is just an optimization of 'base'
        for {
          fileToMutateResult <- filesToMutate match {
            case FileFilter.SingleFileOrFolder(fileOrFolder) =>
              succeed(Right(projectRealPath / fileOrFolder))
            case FileFilter.FileName(fileName) =>
              filterFiles(base, fileName).map(_.map(Path(_)))
          }
          result <-
            fileToMutateResult match {
              case Left(exitCode) =>
                succeed(Left(exitCode))
              case Right(configFileOrFolderToMutate) =>
                val configFileOrFolderToMutateStr =
                  configFileOrFolderToMutate.toString
                IsFile(
                  configFileOrFolderToMutate,
                  if (_)
                    succeed(base.filter(_ == configFileOrFolderToMutateStr))
                  else
                    succeed(base.filter(file => Path(file).startsWith(configFileOrFolderToMutate)))
                ).map(baseFiltered => Right((configFileOrFolderToMutateStr, baseFiltered)))
            }
        } yield result
    }

  private def filterFiles(
      files: Seq[String],
      fileName: String
  ): Instruction[Either[ExitCode, String]] = {
    val filesFiltered: Seq[String] =
      files.collect { case file if file.endsWith(fileName) => file }
    filesFiltered match {
      case Seq() =>
        printLine(s"--filesToMutate '$fileName' does not exist.")
          .map(_ => Left(ExitCode.failure))
      case Seq(singleFile) =>
        succeed(Right(singleFile))
      case _ =>
        printLine(
          s"""--filesToMutate is ambiguous.
             |Files ending with the same path:
             |${filesFiltered.mkString("\n")}""".stripMargin
        ).map(_ => Left(ExitCode.failure))
    }
  }

  private[run] def copyFilesToTempFolder(
      originalProjectPath: Path,
      projectRealPath: Path,
      copyGitFolder: Boolean,
  ): Instruction[Either[ExitCode, Unit]] =
    for {
      // Copy tracked files and untracked files that Git does not ignore.
      gitResultEither <- runResultEither(
        "git",
        GitPaths.projectFiles,
        path = originalProjectPath
      )
      result <- gitResultEither match {
        case Left(commandError) =>
          ConsoleReporter.gitFailure(commandError).map(Left(_))
        case Right(gitResult) =>
          val resultGitFolderCopy: Instruction[Either[ExitCode, Unit]] =
            if (copyGitFolder)
              copyInto(originalProjectPath / ".git", projectRealPath).flatMap {
                case Left(_) =>
                  printLine("Error when copying .git folder.").map(_ => Left(ExitCode.failure))
                case Right(_) =>
                  succeed(Right(()))
              }
            else
              succeed(Right(()))
          resultGitFolderCopy.flatMap {
            case Left(exit) =>
              succeed(Left(exit))
            case Right(_) =>
              for {
                copyResult <- copyRelativeFiles(
                  GitPaths.decode(gitResult),
                  originalProjectPath,
                  projectRealPath
                )
                copyStatus <- copyResult match {
                  case Left(error) =>
                    printLine(s"Error copying project files: $error").map(_ =>
                      Left(ExitCode.failure)
                    )
                  case Right(()) => succeed(Right(()))
                }
              } yield copyStatus
          }
      }
    } yield result

}

object Run {

  def live: ZLayer[CliModule with RunMutations, Nothing, Run] =
    ZLayer(
      for {
        pwd <- ZIO.serviceWithZIO[CliModule](_.pwd)
        runMutations <- ZIO.service[RunMutations]
      } yield new Run(runMutations, pwd)
    )

}
