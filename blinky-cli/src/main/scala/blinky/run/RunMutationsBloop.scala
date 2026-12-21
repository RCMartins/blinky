package blinky.run

import blinky.run.Instruction._
import blinky.run.Utils._
import os.Path

object RunMutationsBloop extends MutationsRunner {

  def initializeRunner(projectPath: Path): Instruction[Either[Throwable, Unit]] =
    runStream(
      "sbt",
      Seq("bloopInstall"),
      envArgs = Setup.defaultEnvArgs,
      path = projectPath
    )

  def initialCompile(
      projectPath: Path,
      compileCommand: String
  ): Instruction[Either[Throwable, Unit]] =
    runResultEither(
      "bloop",
      Seq("compile", escapeString(compileCommand)),
      envArgs = Setup.defaultEnvArgs,
      path = projectPath
    ).flatMap(either => succeed(either.map(_ => ())))

  def fullTestCommand(testCommand: String): String =
    s"bloop test ${escapeString(testCommand)}"

  def vanillaTestRun(
      projectPath: Path,
      testCommand: String
  ): Instruction[Either[Throwable, String]] =
    runBashEither(
      fullTestCommand(testCommand),
      envArgs = Setup.defaultEnvArgs,
      path = projectPath
    )

  // Bloop uses status 32 for both failed tests and test process errors.
  override def isTestFailure(result: os.CommandResult): Boolean =
    result.exitCode == 32 && outputLines(result).exists { line =>
      line.trim.stripPrefix("[info]").trim == "Failed:"
    }

  override def recoverAfterTimeout(projectPath: Path): Instruction[Either[Throwable, Unit]] =
    runBashTimeout("bloop exit", Map.empty, timeout = 5000L, path = projectPath).flatMap {
      case Right(TimeoutResult.Ok) =>
        // Start the server without an active mutant so it cannot inherit a mutation flag.
        runBashTimeout("bloop projects", Setup.defaultEnvArgs, timeout = 15000L, path = projectPath)
          .map {
            case Right(TimeoutResult.Ok)      => Right(())
            case Right(TimeoutResult.Timeout) =>
              Left(new java.io.IOException("Timed out restarting Bloop"))
            case Left(error) => Left(new java.io.IOException("Could not restart Bloop", error))
          }
      case Right(TimeoutResult.Timeout) =>
        succeed(Left(new java.io.IOException("Timed out stopping Bloop")))
      case Left(error) =>
        succeed(
          Left(new java.io.IOException("Could not stop Bloop after a mutant timed out", error))
        )
    }

}
