package fix

import java.io.File
import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite

class PlaceholderExecutionSuite extends AnyFunSuite {

  test("a compound placeholder lambda preserves the baseline and activates the selected mutant") {
    val fixture = _root_.test.TermPlaceholder4
    val java = Paths.get(sys.props("java.home"), "bin", "java").toString
    val classpath = Seq(fixture.getClass, classOf[Option[_]])
      .map(cls => Paths.get(cls.getProtectionDomain.getCodeSource.getLocation.toURI).toString)
      .mkString(File.pathSeparator)

    def evaluate(env: Map[String, String]): String =
      os.proc(java, "-cp", classpath, "test.TermPlaceholder4", "8")
        .call(env = env, propagateEnv = false)
        .out
        .text()
        .trim

    assert(evaluate(Map.empty) == "26")
    assert(evaluate(Map("BLINKY_MUTATION_1" -> "1")) == "-10")
    assert(evaluate(Map("BLINKY_MUTATION_2" -> "1")) == "10")
  }

}
