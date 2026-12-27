package blinky.run

import blinky.run.external.SbtSession
import zio.test._

object SbtSessionTest extends ZIOSpecDefault {
  def spec = suite("Persistent sbt")(
    test("reuse a healthy session, discard timed out sessions and reject crashes") {
      val path = os.temp.dir()
      val script = path / "fake-sbt"
      val session = new SbtSession(script.toString)
      try {
        os.write(
          script,
          """#!/bin/sh
echo started >> starts
cd "$BLINKY_SESSION" || exit 1
while true; do
  while [ ! -f request ]; do sleep 0.02; done
  id=$(cat request)
  rm request
  case "$id" in
    0) echo -n Passed > pending ;;
    1) echo -n Failed > pending ;;
    2) exec sleep 30 ;;
    *) exit 1 ;;
  esac
  mv pending result
done
"""
        )
        os.perms.set(script, "rwx------")
        val baseline = session.run(path, 0, 5000)
        val killed = session.run(path, 1, 5000)
        val timeout = session.run(path, 2, 500)
        val recovered = session.run(path, 0, 5000)
        val crash = session.run(path, 3, 5000)
        val launches = os.read.lines(path / "starts").size
        assertTrue(
          baseline == RunResult.MutantSurvived,
          killed == RunResult.MutantKilled,
          timeout == RunResult.Timeout,
          recovered == baseline,
          launches == 2,
          crash.isInstanceOf[RunResult.RunnerError]
        )
      } finally {
        session.close()
        os.remove.all(path)
      }
    }
  )
}
