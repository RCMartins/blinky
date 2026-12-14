package blinky.internal

import blinky.v0.{BlinkyConfig, MutantRange, Mutators}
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
      suite("calculateGitDiff")(
        test("return empty diff if no output file is defined") {
          val config =
            BlinkyConfig(
              mutantsOutputFile = "",
              filesToMutate = Seq.empty,
              Seq(MutantRange(1, Int.MaxValue)),
              enabledMutators = Mutators.all,
              disabledMutators = Mutators(Nil)
            )

          val original = Lit.Boolean(true)
          assertTrue(new Blinky(config).calculateGitDiff(original, "false") == "")
        }
      )
    )

}
