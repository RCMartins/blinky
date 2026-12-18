/*
rule = Blinky
Blinky.filesToMutate = [all]
Blinky.enabledMutators = [ArithmeticOperators]
 */
package test

object TermPlaceholder4 {
  val combined: Int => Int = _ + 6 * 3

  // Captured variables and nested placeholder owners remain unsupported.
  private val offset = 2
  val captured = List(8).map(_ + offset * 3)
  val capturedLeft = List(8).map(offset * 3 + _)
  val unsupportedOperator = List(8).map(_ + 6 % 3)
  val nested = List(List(8)).map(_.map(_ + 6 * 3))

  def main(args: Array[String]): Unit =
    println(combined(args(0).toInt))
}
