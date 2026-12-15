package blinky.run

import blinky.BuildInfo
import blinky.run.Instruction._
import os.Path

object Setup {

  val defaultEnvArgs: Map[String, String] = Map("BLINKY" -> "true")

  def setupCoursier(path: Path): Instruction[Either[Throwable, String]] =
    runResultEither("coursier", Seq("--help"), path = path).flatMap {
      case Right(_) => succeed(Right("coursier"))
      case _        =>
        runResultEither("cs", Seq("--help"), path = path).flatMap {
          case Right(_) => succeed(Right("cs"))
          case _        => copyExeFromResources("coursier", path).map(_.map(_ => "./coursier"))
        }
    }

  def sbtCompileWithSemanticDB(path: Path): Instruction[Either[Throwable, Unit]] =
    // Setup semanticdb files with sbt compile.
    // (there should probably be a better way to do this...)
    runStream(
      "sbt",
      Seq(
        "set Global / semanticdbEnabled := true",
        s"""set Global / semanticdbVersion := "${BuildInfo.semanticdbVersion}"""",
        "compile"
      ),
      envArgs = defaultEnvArgs,
      path = path
    )

  private def copyExeFromResources(
      name: String,
      path: Path
  ): Instruction[Either[Throwable, Unit]] =
    copyResource(s"/$name", path / name).flatMap {
      case Left(error) => succeed(Left(error))
      case Right(())   => runStream("chmod", Seq("+x", name), path = path)
    }

}
