package blinky.run

import blinky.run.external.OSExternalCalls
import zio.test._

object ProcessDeadlineTest extends ZIOSpecDefault {
  def spec =
    suite("Process deadlines")(
      test("a normal nonzero exit is preserved with its output") {
        val result =
          OSExternalCalls
            .runTimed("sh", Seq("-c", "echo failed >&2; exit 7"), Map.empty, 5000L, os.pwd)
        assertTrue(result.left.toOption.exists {
          case os.SubprocessException(command) =>
            command.exitCode == 7 && command.err.text().contains("failed")
          case _ => false
        })
      },
      test("a timed-out shell cannot leave its child running") {
        val directory = os.temp.dir(dir = os.pwd)
        try {
          val command = """(printf ready > "$1"; sleep 3; printf escaped > "$2") & wait"""
          val started = directory / "started"
          val escaped = directory / "escaped"
          val result = OSExternalCalls.runTimed(
            "sh",
            Seq("-c", command, "sh", started.toString, escaped.toString),
            Map.empty,
            1500L,
            os.pwd
          )
          Thread.sleep(3100L)
          val didStart = os.exists(started)
          val didEscape = os.exists(escaped)
          assertTrue(result == Right(TimeoutResult.Timeout), didStart, !didEscape)
        } finally os.remove.all(directory)
      }
    )
}
