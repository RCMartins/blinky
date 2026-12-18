package blinky.internal

import zio.test.{Spec, TestEnvironment, ZIOSpecDefault, assertTrue}

import scala.meta._

object BlinkyTest extends ZIOSpecDefault {

  def spec: Spec[TestEnvironment, Any] =
    suite("Blinky")(
      test("report the original placeholders and preserve arity for constant replacements") {
        val source = "object Foo { val join: (String, String) => String = _ + _ }".parse[Source].get
        val body = source.collect { case Term.AnonymousFunction(term) => term }.head
        val mutant = Mutant(1, "", "Foo.scala", body, Lit.String(""), needsParens = false)
        val report = mutant.toMutantFile
        assertTrue(
          report.original == "_ + _",
          report.mutated == "(blinkyArg1, blinkyArg2) => \"\""
        )
      },
      suite("MutationDiff")(
        test("include surrounding context for one replacement") {
          val source = "zero\none\ntwo\nthree\nfour\nfive\nsix\nseven\neight\n"
          val offset = source.indexOf("four")
          val diff = MutationDiff.render(source, offset, offset + 4, "FOUR")
          assertTrue(
            diff == "@@ -2,7 +2,7 @@\n one\n two\n three\n-four\n+FOUR\n five\n six\n seven"
          )
        },
        test("account for changed line counts and files without a final newline") {
          val diff = MutationDiff.render("first\nsecond", 0, 5, "new\ncontent")
          assertTrue(
            diff == "@@ -1,2 +1,3 @@\n-first\n+new\n+content\n second\n\\ No newline at end of file"
          )
        },
        test("retain carriage returns in CRLF files") {
          val diff = MutationDiff.render("before\r\ntrue\r\nafter\r\n", 8, 12, "false")
          assertTrue(diff == "@@ -1,3 +1,3 @@\n before\r\n-true\r\n+false\r\n after\r")
        },
        test("produce no diff for identical text") {
          assertTrue(MutationDiff.render("true", 0, 4, "true") == "")
        }
      )
    )

}
