package blinky.run

import blinky.internal.MutantFile
import blinky.run.config.OptionsConfig
import blinky.run.modules.ExternalModule
import zio.{ExitCode, ZIO}
import zio.test._

object ShardReportTest extends ZIOSpecDefault {
  private val first = ShardReport(
    1,
    "test-version",
    "abc",
    Map("testCommand" -> "test"),
    "manifest",
    4L,
    1,
    2,
    2,
    Some(50.0),
    12L,
    List(ReportedMutant(1, "A.scala", Some(3), "killed", Some(12L)))
  )
  private val second = first.copy(
    shardIndex = 2,
    elapsedMillis = 15L,
    mutants = List(ReportedMutant(2, "B.scala", Some(4), "survived", Some(15L)))
  )

  def spec =
    suite("Shard reports")(
      test("stable IDs and shard membership ignore discovery order and checkout location") {
        val root = os.pwd / "first"
        val otherRoot = os.pwd / "second"
        val a = MutantFile(7, "@@ -3,1 +3,1 @@\n-a\n+b", (root / "A.scala").toString, "a", "b")
        val b = MutantFile(2, "@@ -5,1 +5,1 @@\n-x\n+y", (root / "B.scala").toString, "x", "y")
        val original = ShardReport.plan(root, List(b, a))
        val moved = ShardReport.plan(
          otherRoot,
          List(
            a.copy(id = 1, fileName = (otherRoot / "A.scala").toString),
            b.copy(id = 9, fileName = (otherRoot / "B.scala").toString)
          )
        )
        assertTrue(
          ShardReport.select(original, (1, 2)).map(m => m.id -> m.file) == List(1 -> "A.scala"),
          ShardReport.select(moved, (1, 2)).map(m => m.id -> m.file) == List(1 -> "A.scala"),
          ShardReport.select(moved, (2, 2)).map(m => m.id -> m.file) == List(2 -> "B.scala")
        )
      },
      test("combine complete matching shards in any order") {
        val result = ShardReport.validate(List(second, first))
        assertTrue(
          result.exists(report =>
            report.elapsedMillis == 27L && report.mutants.map(_.id).toSet == Set(1, 2)
          )
        )
      },
      test("write reports and apply the threshold to the combined score") {
        ZIO
          .acquireReleaseWith(ZIO.attempt(os.temp.dir()))(dir => ZIO.succeed(os.remove.all(dir))) {
            dir =>
              val mutants = List(
                MutantFile(7, "", "A.scala", "true", "false"),
                MutantFile(9, "", "B.scala", "true", "false")
              )
              val plan = ShardReport.plan(dir, mutants)
              val context = ReportContext("abc", Map("testCommand" -> "test"), dir / "first.json")
              val options = OptionsConfig.default.copy(
                failOnMinimum = true,
                mutationMinimum = 50,
                multiRun = (1, 2)
              )
              val paths = List(context.destination.toString, (dir / "second.json").toString)
              for {
                a <- Interpreter.interpreter(
                  ShardReport.write(
                    context,
                    plan,
                    options,
                    List(MutantAttempt(7, RunResult.MutantKilled, 12)),
                    12
                  )
                )
                b <- Interpreter.interpreter(
                  ShardReport.write(
                    context.copy(destination = dir / "second.json"),
                    plan,
                    options.copy(multiRun = (2, 2)),
                    List(MutantAttempt(9, RunResult.MutantSurvived, 15)),
                    15
                  )
                )
                complete <- Interpreter.interpreter(ShardReport.aggregate(paths.reverse))
                missing <- Interpreter.interpreter(ShardReport.aggregate(paths.take(1)))
              } yield assertTrue(a, b, complete == ExitCode.success, missing == ExitCode.failure)
          }
          .provide(ExternalModule.layer)
      },
      test("reject missing shards, duplicate shards, and mixed manifests") {
        assertTrue(
          ShardReport.validate(List(first)).isLeft,
          ShardReport.validate(List(first, first)).isLeft,
          ShardReport.validate(List(first, second.copy(manifestDigest = "other"))).isLeft,
          ShardReport.validate(List(first, second.copy(revision = "other"))).isLeft
        )
      },
      test("allow explicit untested outcomes and reject missing or duplicate mutant results") {
        val untested = second.mutants.head.copy(status = "untested", durationMillis = None)
        assertTrue(
          ShardReport.validate(List(first, second.copy(mutants = List(untested)))).isRight,
          ShardReport.validate(List(first, second.copy(mutants = Nil))).isLeft,
          ShardReport
            .validate(List(first.copy(mutants = first.mutants ++ first.mutants), second))
            .isLeft
        )
      }
    )
}
