package blinky.run

import blinky.BuildInfo
import blinky.TestSpec.SomeException
import blinky.run.TestInstruction._
import os.{Path, pwd}
import zio.test._

object SetupTest extends ZIOSpecDefault {

  private val path: Path = pwd
  private val someException = SomeException("some exception")

  def spec: Spec[TestEnvironment, TestFailure[Nothing]] =
    suite("Setup")(
      suite("setupCoursier")(
        test("return the correct instruction when 'coursier' is available") {
          testInstruction(
            Setup.setupCoursier(path),
            TestRunResultEither(
              "coursier",
              Seq("--help"),
              Map.empty,
              path,
              mockResult = Right(""),
              TestReturn(Right("coursier"))
            )
          )
        },
        test("return the correct instruction when 'cs' is available") {
          testInstruction(
            Setup.setupCoursier(path),
            TestRunResultEither(
              "coursier",
              Seq("--help"),
              Map.empty,
              path,
              mockResult = Left(new Throwable()),
              TestRunResultEither(
                "cs",
                Seq("--help"),
                Map.empty,
                path,
                mockResult = Right(""),
                TestReturn(Right("cs"))
              )
            )
          )
        },
        test("return the correct instruction when 'coursier and 'cs' is unavailable") {
          testInstruction(
            Setup.setupCoursier(path),
            TestRunResultEither(
              "coursier",
              Seq("--help"),
              Map.empty,
              path,
              mockResult = Left(new Throwable()),
              TestRunResultEither(
                "cs",
                Seq("--help"),
                Map.empty,
                path,
                mockResult = Left(new Throwable()),
                TestCopyResource(
                  "/coursier",
                  path / "coursier",
                  Right(()),
                  TestRunStream(
                    "chmod",
                    Seq("+x", "coursier"),
                    Map.empty,
                    path,
                    Right(()),
                    TestReturn(Right("./coursier"))
                  )
                )
              )
            )
          )
        }
      ),
      suite("sbtCompileWithSemanticDB")(
        test("return the correct instruction") {
          testInstruction(
            Setup.sbtCompileWithSemanticDB(path),
            TestRunStream(
              "sbt",
              Seq(
                "set Global / semanticdbEnabled := true",
                s"""set Global / semanticdbVersion := "${BuildInfo.semanticdbVersion}"""",
                "compile"
              ),
              Map("BLINKY" -> "true"),
              path,
              Right(()),
              TestReturn(Right(()))
            )
          )
        },
        test("return the correct instruction") {
          testInstruction(
            Setup.sbtCompileWithSemanticDB(path),
            TestRunStream(
              "sbt",
              Seq(
                "set Global / semanticdbEnabled := true",
                s"""set Global / semanticdbVersion := "${BuildInfo.semanticdbVersion}"""",
                "compile"
              ),
              Map("BLINKY" -> "true"),
              path,
              Left(someException),
              TestReturn(Left(someException))
            )
          )
        },
      ),
    )

}
