package blinky.run

import blinky.run.Instruction._
import blinky.run.Utils._
import blinky.run.config.OptionsConfig
import zio.ExitCode

object ConsoleReporter {

  def reportMutationResult(
      results: Seq[(Int, RunResult)],
      totalTime: Long,
      numberOfMutants: Int,
      options: OptionsConfig
  ): Instruction[Boolean] = {
    val mutantsToTestSize = results.size
    val mutantsToTestPerc = mutantsToTestSize * 100 / numberOfMutants
    val totalKilled = results.count(_._2 == RunResult.MutantKilled)
    val totalSurvived = results.count(_._2 == RunResult.MutantSurvived)
    val totalTimedOut = results.count(_._2 == RunResult.Timeout)
    val totalErrors = results.count(_._2.isInstanceOf[RunResult.RunnerError])
    val totalUntested = numberOfMutants - mutantsToTestSize
    val score = totalKilled * 100.0 / numberOfMutants
    val scoreFormatted = "%4.1f".format((score * 10).floor / 10)
    val complete = totalKilled + totalSurvived == numberOfMutants
    val avgTimeFormatted = {
      val avgTime =
        if (mutantsToTestSize == 0) 0.0 else (totalTime / 100.0 / mutantsToTestSize).ceil / 10.0
      "%3.1f".format(avgTime)
    }

    for {
      _ <- printLine(
        s"""
           |Mutation Results:
           |Total mutants found: $numberOfMutants
           |Total mutants tested: $mutantsToTestSize  ($mutantsToTestPerc%)
           |
           |Total Time (seconds): ${totalTime / 1000}
           |Average time each (seconds): $avgTimeFormatted
           |
           |Mutants Killed: ${green(totalKilled.toString)}
           |Mutants Survived: ${red(totalSurvived.toString)}
           |Mutants timed out: $totalTimedOut
           |Runner errors: $totalErrors
           |Mutants untested: $totalUntested
           |Score: $scoreFormatted%
           |""".stripMargin
      )

      result <-
        if (totalErrors > 0)
          printLine(red("Mutation run failed because the test runner encountered an error."))
            .map(_ => false)
        else if (options.failOnMinimum && !complete)
          printLine(red("Cannot satisfy the mutation threshold with an incomplete run."))
            .map(_ => false)
        else if (options.failOnMinimum) {
          val minimum = options.mutationMinimum
          if (score < minimum)
            printLine(
              red(s"Mutation score is below minimum [$scoreFormatted% < $minimum%]")
            ) *> Instruction.succeed(false)
          else
            printLine(
              green(s"Mutation score is above minimum [$scoreFormatted% >= $minimum%]")
            ) *> Instruction.succeed(true)
        } else
          succeed(true)
    } yield result
  }

  val filesToMutateIsEmpty: Instruction[Unit] =
    printLine(
      s"""${green("0 files to mutate because no code change found due to --onlyMutateDiff flag.")}
         |If you want all files to be tested regardless use --onlyMutateDiff=false
         |""".stripMargin
    )
  def gitFailure(error: Throwable): Instruction[ExitCode] =
    printLine(
      s"""${red("GIT command error:")}
         |${error.getMessage}
         |""".stripMargin
    ).map(_ => ExitCode.failure)

}
