package blinky.run.external

import blinky.run.{RunResult, Setup}
import scala.util.control.NonFatal

private[run] final class SbtSession(executable: String = "sbt") {
  private var active = Option.empty[(os.SubProcess, os.Path)]
  private var installed = false

  private def start(path: os.Path): (os.SubProcess, os.Path) = {
    require(!sys.env.keys.exists(_.startsWith("BLINKY_MUTATION_")), "Inherited mutation variable")
    if (!installed) {
      val source = getClass.getResourceAsStream("/blinky-session.sbt")
      try java.nio.file.Files.copy(source, (path / "blinky-session.sbt").toNIO)
      finally source.close()
      installed = true
    }
    val directory = os.temp.dir(dir = path)
    val process = os
      .proc(executable, "blinkySession")
      .spawn(
        cwd = path,
        env = Setup.defaultEnvArgs + ("BLINKY_SESSION" -> directory.toString),
        stdout = os.Inherit,
        stderr = os.Inherit
      )
    val session = (process, directory)
    active = Some(session)
    session
  }

  def run(path: os.Path, id: Int, timeout: Long): RunResult = {
    val startTime = System.nanoTime()
    def expired = (System.nanoTime() - startTime) / 1000000L >= timeout
    try {
      val (process, dir) = active.getOrElse(start(path))
      val result = dir / "result"
      os.write(dir / "next", id.toString)
      os.move(dir / "next", dir / "request")
      while (!expired && process.isAlive() && !os.exists(result)) Thread.sleep(20)
      if (expired) {
        close()
        RunResult.Timeout
      } else {
        require(process.isAlive(), "sbt session exited unexpectedly")
        val response = os.read(result)
        os.remove(result)
        response match {
          case "Passed" => RunResult.MutantSurvived
          case "Failed" => RunResult.MutantKilled
          case _ => throw new IllegalStateException("sbt test execution failed or no suites ran")
        }
      }
    } catch { case NonFatal(error) => close(); RunResult.RunnerError(error) }
  }

  def close(): Unit = {
    active.foreach { case (process, _) => OSExternalCalls.terminate(process) }
    active = None
  }
}
