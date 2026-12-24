package blinky.run

import blinky.run.Instruction._
import os.Path

object PersistentSbt extends MutationsRunner {
  private val Compile = -2
  private val Baseline = 0
  private def request(path: Path, id: Int): Instruction[Either[Throwable, Unit]] =
    SessionRequest(
      path,
      id,
      600000L,
      {
        case RunResult.MutantSurvived     => succeed(Right(()))
        case RunResult.RunnerError(error) => succeed(Left(error))
        case other => succeed(Left(new IllegalStateException(s"sbt session failed: $other")))
      }
    )

  def initializeRunner(projectPath: Path): Instruction[Either[Throwable, Unit]] = succeed(Right(()))
  def initialCompile(
      projectPath: Path,
      compileCommand: String
  ): Instruction[Either[Throwable, Unit]] =
    if (compileCommand == "Test/compile") request(projectPath, Compile)
    else succeed(Left(new IllegalArgumentException("sbt-persistent requires Test/compile")))

  override def recoverAfterTimeout(projectPath: Path): Instruction[Either[Throwable, Unit]] =
    request(projectPath, Compile)

  def fullTestCommand(testCommand: String): String = s"sbt-persistent $testCommand"

  override def displayCommand(testCommand: String): String = fullTestCommand(testCommand)
  override def runTest(path: Path, command: String, id: Int, limit: Long): Instruction[RunResult] =
    SessionRequest(path, id, limit, result => succeed(result))

  def vanillaTestRun(
      projectPath: Path,
      testCommand: String
  ): Instruction[Either[Throwable, String]] =
    if (testCommand == "test") request(projectPath, Baseline).map(_.map(_ => "Baseline passed"))
    else succeed(Left(new IllegalArgumentException("sbt-persistent requires test")))
}
