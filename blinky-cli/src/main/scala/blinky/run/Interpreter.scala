package blinky.run

import blinky.cli.Cli.InterpreterEnvironment
import blinky.run.Instruction._
import blinky.run.external.ExternalCalls
import blinky.run.modules.ExternalModule
import zio.{URIO, ZIO}

import scala.annotation.tailrec

object Interpreter {

  def interpreter[A](
      initialProgram: Instruction[A]
  ): URIO[InterpreterEnvironment, A] =
    for {
      externalCalls <- ZIO.serviceWithZIO[ExternalModule](_.external)
      result <- ZIO.attemptBlockingInterrupt(interpreterFully(externalCalls, initialProgram)).orDie
    } yield result

  private def interpreterFully[A](
      externalCalls: ExternalCalls,
      initialProgram: Instruction[A]
  ): A = {
    val session = new external.SbtSession
    var temporaryDirectories = List.empty[os.Path]

    @tailrec
    def interpreterNext(program: Instruction[A]): A =
      program match {
        case Return(value) =>
          value()
        case Empty(next) =>
          interpreterNext(next)
        case PrintLine(line, next) =>
          Console.out.println(line)
          interpreterNext(next)
        case PrintErrorLine(line, next) =>
          Console.err.println(line)
          interpreterNext(next)
        case MakeTemporaryDirectory(next) =>
          val path = externalCalls.makeTemporaryDirectory()
          path.foreach(directory => temporaryDirectories = directory :: temporaryDirectories)
          interpreterNext(next(path))
        case MakeDirectory(path, next) =>
          val result = externalCalls.makeDirectory(path)
          interpreterNext(next(result))
        case SessionRequest(path, id, timeout, next) =>
          interpreterNext(next(session.run(path, id, timeout)))
        case RunStream(op, args, envArgs, path, next) =>
          val result = externalCalls.runStream(op, args, envArgs, path)
          interpreterNext(next(result))
        case RunResultEither(op, args, envArgs, path, next) =>
          val result = externalCalls.runResult(op, args, envArgs, path)
          interpreterNext(next(result))
        case RunResultTimeout(op, args, envArgs, timeout, path, next) =>
          val result = externalCalls.runTimed(op, args, envArgs, timeout, path)
          interpreterNext(next(result))
        case CopyInto(from, to, next) =>
          val result = externalCalls.copyInto(from, to)
          interpreterNext(next(result))
        case CopyResource(resource, destinationPath, next) =>
          val result = externalCalls.copyResource(resource, destinationPath)
          interpreterNext(next(result))
        case WriteFile(path, content, next) =>
          val result = externalCalls.writeFile(path, content)
          interpreterNext(next(result))
        case ReadFile(path, next) =>
          val content = externalCalls.readFile(path)
          interpreterNext(next(content))
        case IsFile(path, next) =>
          val isFile = externalCalls.isFile(path)
          interpreterNext(next(isFile))
        case CopyRelativeFiles(filesToCopy, fromPath, toPath, next) =>
          val result = externalCalls.copyRelativeFiles(filesToCopy, fromPath, toPath)
          interpreterNext(next(result))
        case LsFiles(basePath, next) =>
          val result = externalCalls.listFiles(basePath)
          interpreterNext(next(result))
      }

    try interpreterNext(initialProgram)
    finally
      try session.close()
      finally
        temporaryDirectories.foreach { directory =>
          scala.util.Try(externalCalls.removeTemporaryDirectory(directory)).failed.foreach { error =>
            Console.err.println(s"Could not remove temporary workspace $directory: $error")
          }
        }
  }

}
