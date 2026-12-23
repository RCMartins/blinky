package blinky.run

import blinky.TestSpec._
import blinky.run.ConsoleReporter._
import blinky.run.Instruction.PrintLine
import blinky.run.RunResult._
import blinky.run.TestInstruction._
import blinky.run.config.OptionsConfig
import zio.ExitCode
import zio.test._

import scala.annotation.tailrec

object ConsoleReporterTest extends ZIOSpecDefault {

  def spec: Spec[TestEnvironment, TestFailure[Nothing]] =
    suite("ConsoleReporter")(
      test("print the mutation score") {
        val (result, out) =
          testReportMutationResult(
            Seq((1, MutantKilled), (2, MutantKilled), (3, MutantSurvived)),
            1200L,
            numberOfMutants = 10,
            OptionsConfig.default.copy(failOnMinimum = false)
          )

        assertTrue(
          out ==
            s"""
               |Mutation Results:
               |Total mutants found: 10
               |Total mutants tested: 3  (30%)
               |
               |Total Time (seconds): 1
               |Average time each (seconds): 0.4
               |
               |Mutants Killed: ${greenText("2")}
               |Mutants Survived: ${redText("1")}
               |Mutants timed out: 0
               |Runner errors: 0
               |Mutants untested: 7
               |Score: 20.0%
               |
               |""".stripMargin,
          result
        )
      },
      test("print the mutation score when failOnMinimum flag is on (score == minimum)") {
        val (result, out) =
          testReportMutationResult(
            Seq(
              (123, MutantKilled),
              (234, MutantKilled),
              (345, MutantSurvived),
              (456, MutantSurvived)
            ),
            12400L,
            numberOfMutants = 4,
            OptionsConfig.default.copy(failOnMinimum = true, mutationMinimum = 50.0)
          )

        assertTrue(
          out ==
            s"""
               |Mutation Results:
               |Total mutants found: 4
               |Total mutants tested: 4  (100%)
               |
               |Total Time (seconds): 12
               |Average time each (seconds): 3.1
               |
               |Mutants Killed: ${greenText("2")}
               |Mutants Survived: ${redText("2")}
               |Mutants timed out: 0
               |Runner errors: 0
               |Mutants untested: 0
               |Score: 50.0%
               |
               |${greenText("Mutation score is above minimum [50.0% >= 50.0%]")}
               |""".stripMargin,
          result
        )
      },
      test("print the mutation score when failOnMinimum flag is on (score < minimum)") {
        val (result, out) =
          testReportMutationResult(
            Seq((123, MutantKilled), (345, MutantSurvived), (456, MutantSurvived)),
            12301L,
            numberOfMutants = 3,
            OptionsConfig.default.copy(failOnMinimum = true, mutationMinimum = 33.4)
          )

        assertTrue(
          out ==
            s"""
               |Mutation Results:
               |Total mutants found: 3
               |Total mutants tested: 3  (100%)
               |
               |Total Time (seconds): 12
               |Average time each (seconds): 4.2
               |
               |Mutants Killed: ${greenText("1")}
               |Mutants Survived: ${redText("2")}
               |Mutants timed out: 0
               |Runner errors: 0
               |Mutants untested: 0
               |Score: 33.3%
               |
               |${redText("Mutation score is below minimum [33.3% < 33.4%]")}
               |""".stripMargin,
          !result
        )
      },
      test("timeouts and untested mutants cannot satisfy a threshold") {
        val (result, out) = testReportMutationResult(
          Seq(1 -> MutantKilled, 2 -> Timeout),
          1000L,
          4,
          OptionsConfig.default.copy(failOnMinimum = true, mutationMinimum = 25.0)
        )
        assertTrue(
          !result,
          out.contains("Score: 25.0%"),
          out.contains("Mutants timed out: 1"),
          out.contains("Mutants untested: 2"),
          out.contains("incomplete run")
        )
      },
      test("runner errors fail even when there is no score threshold") {
        val (result, out) = testReportMutationResult(
          Seq(1 -> RunnerError(new IllegalStateException("runner unavailable"))),
          1000L,
          1,
          OptionsConfig.default
        )
        assertTrue(!result, out.contains("Runner errors: 1"), out.contains("Score:  0.0%"))
      },
      test("threshold uses the unrounded score") {
        val (result, _) = testReportMutationResult(
          Seq(1 -> MutantKilled, 2 -> MutantSurvived, 3 -> MutantSurvived),
          1000L,
          3,
          OptionsConfig.default.copy(failOnMinimum = true, mutationMinimum = 33.32)
        )
        assertTrue(result)
      },
      suite("filesToMutateIsEmpty")(
        test("print the correct message used when the filesToMutate is empty") {
          testInstruction(
            ConsoleReporter.filesToMutateIsEmpty,
            TestPrintLine(
              s"""${greenText(
                  "0 files to mutate because no code change found due to --onlyMutateDiff flag."
                )}
                 |If you want all files to be tested regardless use --onlyMutateDiff=false
                 |""".stripMargin,
              TestReturn(())
            )
          )
        }
      ),
      suite("gitIssues")(
        test("print the correct message used when the filesToMutate is empty") {
          val gitError: String =
            "fatal: ambiguous argument 'main': unknown revision or path not in the working tree."
          testInstruction(
            ConsoleReporter.gitFailure(new Throwable(gitError)),
            TestPrintLine(
              s"""${redText("GIT command error:")}
                 |$gitError
                 |""".stripMargin,
              TestReturn(ExitCode.failure)
            )
          )
        }
      )
    )

  private def testReportMutationResult(
      results: Seq[(Int, RunResult)],
      totalTime: Long,
      numberOfMutants: Int,
      options: OptionsConfig
  ): (Boolean, String) = {

    @tailrec
    def getReturn(instruction: Instruction[Boolean], out: String): (Boolean, String) =
      instruction match {
        case Instruction.Return(value) =>
          (value(), out)
        case PrintLine(line, next) =>
          getReturn(next, out ++ line + "\n")
        case _ =>
          ???
      }

    getReturn(reportMutationResult(results, totalTime, numberOfMutants, options), "")
  }

}
