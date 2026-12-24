package blinky.run

import os.Path

trait MutationsRunner {

  def initializeRunner(projectPath: Path): Instruction[Either[Throwable, Unit]]

  def initialCompile(
      projectPath: Path,
      compileCommand: String
  ): Instruction[Either[Throwable, Unit]]

  def fullTestCommand(testCommand: String): String

  def displayCommand(testCommand: String): String =
    s"""bash -c "${fullTestCommand(testCommand)}""""

  def runTest(path: Path, command: String, id: Int, limit: Long): Instruction[RunResult] =
    Instruction
      .runBashTimeout(
        fullTestCommand(command),
        envArgs = Setup.defaultEnvArgs + (s"BLINKY_MUTATION_$id" -> "1"),
        timeout = limit,
        path = path
      )
      .map(RunMutations.classifyResult(this, _))

  def vanillaTestRun(
      projectPath: Path,
      testCommand: String
  ): Instruction[Either[Throwable, String]]

  def isTestFailure(result: os.CommandResult): Boolean = false

  protected def outputLines(result: os.CommandResult): Iterator[String] =
    (result.out.text() + "\n" + result.err.text()).replaceAll("\u001b\\[[0-9;]*m", "").linesIterator

  def recoverAfterTimeout(
      @scala.annotation.unused projectPath: Path
  ): Instruction[Either[Throwable, Unit]] =
    Instruction.succeed(Right(()))

}
