package blinky.run.external

import blinky.run.TimeoutResult
import os.{Path, ProcessOutput, RelPath}

import java.nio.file.{Files, Paths}
import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters._
import scala.util.Try

object OSExternalCalls extends ExternalCalls {

  def runStream(
      op: String,
      args: Seq[String],
      envArgs: Map[String, String],
      path: Path
  ): Either[Throwable, Unit] =
    Try {
      val process = spawn(
        op +: args,
        envArgs,
        path,
        ProcessOutput.Readlines(println),
        ProcessOutput.Readlines(Console.err.println)
      )
      try {
        process.join()
        check(os.CommandResult(op +: args, process.exitCode(), Seq.empty))
        ()
      } finally terminate(process)
    }.toEither

  def runResult(
      op: String,
      args: Seq[String],
      envArgs: Map[String, String],
      path: Path
  ): Either[Throwable, String] =
    capture(op +: args, envArgs, path, None).map { result =>
      val output = result.get.out.text()
      // Git path lists are NUL-delimited and can contain leading or trailing whitespace.
      if (output.endsWith("\u0000")) output else output.trim
    }

  def runTimed(
      op: String,
      args: Seq[String],
      envArgs: Map[String, String],
      timeout: Long,
      path: Path
  ): Either[Throwable, TimeoutResult] =
    capture(op +: args, envArgs, path, Some(timeout)).map {
      case Some(_) => TimeoutResult.Ok
      case None    => TimeoutResult.Timeout
    }

  private def capture(
      command: Seq[String],
      env: Map[String, String],
      path: Path,
      timeout: Option[Long]
  ): Either[Throwable, Option[os.CommandResult]] =
    Try {
      val chunks = new ConcurrentLinkedQueue[Either[geny.Bytes, geny.Bytes]]
      val stdout = ProcessOutput.ReadBytes((bytes, size) =>
        chunks.add(Left(new geny.Bytes(java.util.Arrays.copyOf(bytes, size))))
      )
      val stderr = ProcessOutput.ReadBytes((bytes, size) =>
        chunks.add(Right(new geny.Bytes(java.util.Arrays.copyOf(bytes, size))))
      )
      val process = spawn(command, env, path, stdout, stderr)
      try
        if (process.waitFor(timeout.getOrElse(-1L))) {
          process.join()
          Some(
            check(os.CommandResult(command, process.exitCode(), chunks.iterator().asScala.toVector))
          )
        } else None
      finally terminate(process)
    }.toEither

  private def spawn(
      command: Seq[String],
      env: Map[String, String],
      path: Path,
      stdout: ProcessOutput,
      stderr: ProcessOutput
  ): os.SubProcess =
    os.proc(command.map(os.Shellable.StringShellable): _*)
      .spawn(cwd = path, env = env, stdout = stdout, stderr = stderr)

  private def check(result: os.CommandResult): os.CommandResult =
    if (result.exitCode == 0) result else throw os.SubprocessException(result)

  private[external] def terminate(process: os.SubProcess): Unit =
    if (process.isAlive()) {
      val descendants = process.wrapped.descendants()
      try descendants.forEach(_.destroyForcibly())
      finally {
        descendants.close()
        process.destroy(shutdownGracePeriod = 0)
        val _ = process.waitFor(1000L)
      }
    }

  def removeTemporaryDirectory(path: Path): Unit =
    os.remove.all(path)

  def makeTemporaryDirectory(): Either[Throwable, Path] =
    Try(os.temp.dir()).toEither

  def makeDirectory(path: Path): Either[Throwable, Unit] =
    Try(os.makeDir(path)).toEither

  def copyInto(from: Path, to: Path): Either[Throwable, Unit] =
    Try(os.copy.into(from, to)).toEither

  def writeFile(filePath: Path, content: String): Either[Throwable, Unit] =
    Try(os.write(filePath, content)).toEither

  def readFile(path: Path): Either[Throwable, String] =
    Try(os.read(path)).toEither

  def isFile(path: Path): Boolean =
    os.isFile(path)

  def copyRelativeFiles(
      filesToCopy: Seq[RelPath],
      fromPath: Path,
      toPath: Path
  ): Either[Throwable, Unit] =
    Try(
      filesToCopy.foreach { fileToCopy =>
        val fromFile = fromPath / fileToCopy
        if (os.exists(fromFile)) {
          os.makeDir.all(toPath / fileToCopy / os.up)
          os.copy.into(fromFile, toPath / fileToCopy / os.up, replaceExisting = true)
        }
      }
    ).toEither

  def copyResource(
      resource: String,
      destinationPath: Path
  ): Either[Throwable, Unit] =
    Try(
      Files.copy(
        getClass.getResource(resource).openStream,
        Paths.get(destinationPath.toString)
      )
    ).toEither.map(_ => ())

  def listFiles(basePath: Path): Either[Throwable, Seq[String]] =
    Try(os.walk(basePath).map(_.toString)).toEither

}
