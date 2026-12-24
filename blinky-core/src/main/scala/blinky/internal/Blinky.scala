package blinky.internal

import better.files.File
import blinky.v0.{BlinkyConfig, MutantRange}
import metaconfig.Configured
import scalafix.v1._
import zio.json.EncoderOps

import java.util.concurrent.atomic.AtomicInteger
import scala.meta._
import scala.meta.inputs.Input.VirtualFile
import scala.util.Try

class Blinky(config: BlinkyConfig) extends SemanticRule("Blinky") {
  private val mutationId: AtomicInteger = new AtomicInteger(1)
  private val mutantsOutputFileOpt: Option[File] =
    Some(config.mutantsOutputFile).filter(_.nonEmpty).map(File(_))
  mutantsOutputFileOpt.foreach(_.createFileIfNotExists())
  private val specificMutants: Seq[MutantRange] =
    config.specificMutants

  private def nextIndex: Int = mutationId.getAndIncrement()

  private val fileShouldBeMutated: String => Boolean =
    if (config.filesToMutate == Seq("all"))
      (_: String) => true
    else
      config.filesToMutate.toSet

  def this() = this(BlinkyConfig.default)

  override def withConfiguration(config: Configuration): Configured[Rule] =
    config.conf
      .getOrElse(name.value)(BlinkyConfig.default)
      .map(new Blinky(_))

  override def fix(implicit doc: SemanticDocument): Patch = {
    val VirtualFile(fileName, fileText) = doc.input

    if (!fileShouldBeMutated(fileName))
      Patch.empty
    else {
      val findMutations: FindMutations = new FindMutations(config.activeMutators, doc)

      def createPatch(
          mutantSeq: Seq[Mutant],
          needsParens: Boolean
      ): Option[(Patch, Seq[Mutant])] =
        mutantSeq.headOption.map(_.original).map { original =>
          val (_, mutatedStr) =
            mutantSeq.map(mutant => (mutant.id, mutant.mutated)).foldRight((0, original)) {
              case ((id, mutatedTerm), (_, originalTerm)) =>
                val mutantId = Lit.String(s"BLINKY_MUTATION_$id")
                val result =
                  q"""if (_root_.scala.sys.env.contains($mutantId)) ($mutatedTerm) else ($originalTerm)"""
                (0, result)
            }

          val actualNeedsParens: Boolean =
            needsParens &&
              !(Try(fileText.charAt(original.pos.start - 1)).toOption.contains('(') &&
                Try(fileText.charAt(original.pos.end)).toOption.contains(')'))
          val replacement = PlaceholderLambda.render(original, mutatedStr, actualNeedsParens)
          (Patch.replaceTree(original, replacement), mutantSeq)
        }

      val profiling = sys.props.get("blinky.profile").contains("true")
      val start = if (profiling) System.nanoTime() else 0L
      val candidates = findMutations.topTreeMutations(doc.tree)
      val discovery = if (profiling) System.nanoTime() - start else 0L
      var diffNanos = 0L
      val recordDiff: Option[Long => Unit] =
        if (profiling) Some(elapsed => diffNanos += elapsed) else None

      val (finalPatch, mutantsFound): (Seq[Patch], Seq[Seq[Mutant]]) =
        candidates.flatMap { case (original, MutatedTerms(mutantsFound, needsParens)) =>
          val mutantsSeq =
            mutantsFound
              .filterNot(_.structure == original.structure)
              .flatMap { mutated =>
                val mutantIndex = nextIndex
                if (specificMutants.exists(_.contains(mutantIndex)))
                  Some(
                    createMutant(original, mutated, needsParens, fileName, mutantIndex, recordDiff)
                  )
                else
                  None
              }
          createPatch(mutantsSeq, needsParens = needsParens)
        }.unzip

      val mutants = mutantsFound.flatten
      if (profiling)
        System.err.println(
          s"blinky.profile discoveryNs=$discovery diffNs=$diffNanos mutants=${mutants.size} file=$fileName"
        )
      saveNewMutantsToFile(mutants)
      finalPatch.asPatch
    }
  }

  private def createMutant(
      original: Term,
      mutated: Term,
      needsParens: Boolean,
      fileName: String,
      mutantIndex: Int,
      recordDiff: Option[Long => Unit]
  ): Mutant = {
    val diff = mutantsOutputFileOpt.fold("") { _ =>
      val pos = original.pos
      val replacement = PlaceholderLambda.render(original, mutated, needsParens)
      val start = if (recordDiff.isDefined) System.nanoTime() else 0L
      val rendered = MutationDiff.render(pos.input.text, pos.start, pos.end, replacement)
      recordDiff.foreach(record => record(System.nanoTime() - start))
      rendered
    }
    Mutant(mutantIndex, diff, fileName, original, mutated, needsParens)
  }

  private[internal] def saveNewMutantsToFile(mutantsFound: Seq[Mutant]): Unit =
    mutantsOutputFileOpt.foreach { mutantsOutputFile =>
      val jsonMutationReport: Seq[String] =
        mutantsFound.map(mutant => mutant.toMutantFile.toJson)
      mutantsOutputFile.appendLines(jsonMutationReport: _*)
    }

}
