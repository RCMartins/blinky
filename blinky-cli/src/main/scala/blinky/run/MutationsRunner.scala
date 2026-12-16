package blinky.run

import os.Path

trait MutationsRunner {

  def initializeRunner(projectPath: Path): Instruction[Either[Throwable, Unit]]

  def initialCompile(
      projectPath: Path,
      compileCommand: String
  ): Instruction[Either[Throwable, Unit]]

  def fullTestCommand(testCommand: String): String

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
