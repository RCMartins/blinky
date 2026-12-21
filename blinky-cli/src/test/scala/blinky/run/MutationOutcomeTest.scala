package blinky.run

import zio.test._

object MutationOutcomeTest extends ZIOSpecDefault {
  private def failure(code: Int, output: String): Left[Throwable, Nothing] =
    Left(
      os.SubprocessException(
        os.proc("sh", "-c", "printf '%s' \"$1\"; exit \"$2\"", "sh", output, code.toString)
          .call(check = false)
      )
    )

  def spec =
    suite("Mutation outcome classification")(
      test("recognizes concrete sbt and Bloop test failures") {
        assertTrue(
          RunMutations.classifyResult(RunMutationsSBT, failure(1, "[error] Failed tests:\n")) ==
            RunResult.MutantKilled,
          RunMutations.classifyResult(RunMutationsBloop, failure(32, "[info] Failed:\n")) ==
            RunResult.MutantKilled
        )
      },
      test("compilation errors, missing executables, and timeouts are separate outcomes") {
        assertTrue(
          RunMutations
            .classifyResult(RunMutationsSBT, failure(1, "[error] Compilation failed"))
            .isInstanceOf[RunResult.RunnerError],
          RunMutations
            .classifyResult(RunMutationsBloop, failure(127, "bloop: command not found"))
            .isInstanceOf[RunResult.RunnerError],
          RunMutations.classifyResult(RunMutationsSBT, Right(TimeoutResult.Timeout)) ==
            RunResult.Timeout
        )
      }
    )
}
