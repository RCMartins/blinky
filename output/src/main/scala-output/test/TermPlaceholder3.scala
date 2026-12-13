package test

object TermPlaceholder3 {
  val subtract: (Int, Int) => Int = (blinkyArg1, blinkyArg2) => if (???) blinkyArg1 + blinkyArg2 else blinkyArg1 - blinkyArg2
  val join: (String, String) => String = (blinkyArg1, blinkyArg2) => if (???) "mutated!" else if (???) "" else blinkyArg1 + blinkyArg2
  def trimList(list: List[String]): List[String] = list.map(blinkyArg1 => if (???) blinkyArg1 else blinkyArg1.trim)
  val invert = List(true, false).map(blinkyArg1 => if (???) blinkyArg1 else !blinkyArg1)
  val both: (Boolean, Boolean) => Boolean = (blinkyArg1, blinkyArg2) => if (???) blinkyArg1 || blinkyArg2 else blinkyArg1 && blinkyArg2

  // Keep typed, chained, nested and captured expressions unchanged.
  val typed = List(1).map((_: Int) + 2)
  val chained = List(" a ").map(_.trim.trim)
  val nested = List(List(2)).map(_.map(_ * 2))
  val blinkyArg1 = 2
  val captured = List(1).map(_ + blinkyArg1)
}
