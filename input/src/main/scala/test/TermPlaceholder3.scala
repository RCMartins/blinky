/*
rule = Blinky
Blinky.filesToMutate = [all]
Blinky.enabledMutators = [ArithmeticOperators, ConditionalExpressions, ScalaStrings]
 */
package test

object TermPlaceholder3 {
  val subtract: (Int, Int) => Int = _ - _
  val join: (String, String) => String = _ + _
  def trimList(list: List[String]): List[String] = list.map(_.trim)
  val invert = List(true, false).map(!_)
  val both: (Boolean, Boolean) => Boolean = _ && _

  // Keep typed, chained, nested and captured expressions unchanged.
  val typed = List(1).map((_: Int) + 2)
  val chained = List(" a ").map(_.trim.trim)
  val nested = List(List(2)).map(_.map(_ * 2))
  val blinkyArg1 = 2
  val captured = List(1).map(_ + blinkyArg1)
}
