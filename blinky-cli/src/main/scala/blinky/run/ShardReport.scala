package blinky.run

import blinky.BuildInfo
import blinky.internal.MutantFile
import blinky.run.Instruction.{printErrorLine, printLine, readFile, writeFile}
import blinky.run.config.OptionsConfig
import zio.ExitCode
import zio.json._

private[blinky] final case class ReportContext(
    revision: String,
    configuration: Map[String, String],
    destination: os.Path
)

private[run] final case class MutantAttempt(id: Int, result: RunResult, durationMillis: Long)

private[run] final case class ReportedMutant(
    id: Int,
    file: String,
    line: Option[Int],
    status: String,
    durationMillis: Option[Long]
)

private[run] object ReportedMutant {
  implicit val codec: JsonCodec[ReportedMutant] = DeriveJsonCodec.gen[ReportedMutant]

  def toResult(status: String): Option[RunResult] = status match {
    case "killed"       => Some(RunResult.MutantKilled)
    case "survived"     => Some(RunResult.MutantSurvived)
    case "timeout"      => Some(RunResult.Timeout)
    case "runner-error" =>
      Some(RunResult.RunnerError(new IllegalStateException("Shard runner error")))
    case _ => None
  }

  def status(result: RunResult): String = result match {
    case RunResult.MutantKilled   => "killed"
    case RunResult.MutantSurvived => "survived"
    case RunResult.Timeout        => "timeout"
    case _: RunResult.RunnerError => "runner-error"
  }
}

private[run] final case class ShardReport(
    schemaVersion: Int,
    blinkyVersion: String,
    revision: String,
    configuration: Map[String, String],
    manifestDigest: String,
    seed: Long,
    shardIndex: Int,
    shardCount: Int,
    totalMutants: Int,
    minimum: Option[Double],
    elapsedMillis: Long,
    mutants: List[ReportedMutant]
)

private[blinky] object ShardReport {
  private val schemaVersion = 1
  private val header = """@@ -(\d+)(?:,\d+)? \+\d+(?:,\d+)? @@.*""".r
  private implicit val codec: JsonCodec[ShardReport] = DeriveJsonCodec.gen[ShardReport]

  private[run] final case class PlannedMutant(id: Int, file: String, mutant: MutantFile)

  private[run] def plan(projectPath: os.Path, mutants: List[MutantFile]): List[PlannedMutant] =
    mutants
      .map { mutant =>
        val path = java.nio.file.Paths.get(mutant.fileName)
        val root = projectPath.toNIO
        val relative = if (path.isAbsolute && path.startsWith(root)) root.relativize(path) else path
        (relative.toString.replace(java.io.File.separatorChar, '/'), mutant)
      }
      .sortBy { case (file, mutant) =>
        (file, mutant.diff, mutant.original, mutant.mutated, mutant.id)
      }
      .zipWithIndex
      .map { case ((file, mutant), index) => PlannedMutant(index + 1, file, mutant) }

  private[run] def select(
      plan: List[PlannedMutant],
      shard: (Int, Int)
  ): List[PlannedMutant] =
    plan.filter(m => belongsTo(m.id, shard._1, shard._2))

  private def belongsTo(id: Int, index: Int, count: Int): Boolean =
    (id - 1) % count == index - 1

  private[run] def write(
      context: ReportContext,
      plan: List[PlannedMutant],
      options: OptionsConfig,
      results: Seq[MutantAttempt],
      elapsedMillis: Long
  ): Instruction[Boolean] = {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    plan.foreach { entry =>
      val canonical = entry.mutant.copy(id = entry.id, fileName = entry.file).toJson
      digest.update((canonical + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8))
    }
    val attempts = results.iterator.map(attempt => attempt.id -> attempt).toMap
    val mutants = select(plan, options.multiRun).map { entry =>
      val attempt = attempts.get(entry.mutant.id)
      val line = entry.mutant.diff.linesIterator.nextOption().collect { case header(start) =>
        val contextLines = entry.mutant.diff.linesIterator.drop(1).takeWhile(_.startsWith(" ")).size
        start.toInt + contextLines
      }
      ReportedMutant(
        entry.id,
        entry.file,
        line,
        attempt.fold("untested")(a => ReportedMutant.status(a.result)),
        attempt.map(_.durationMillis)
      )
    }
    val report = ShardReport(
      schemaVersion,
      BuildInfo.version,
      context.revision,
      context.configuration,
      digest.digest().iterator.map(byte => f"${byte & 0xff}%02x").mkString,
      options.seed,
      options.multiRun._1,
      options.multiRun._2,
      plan.size,
      Option.when(options.failOnMinimum)(options.mutationMinimum),
      elapsedMillis,
      mutants
    )
    writeFile(context.destination, report.toJson + "\n").flatMap {
      case Left(error) =>
        printErrorLine(s"Could not write shard report ${context.destination}: $error").map(_ =>
          false
        )
      case Right(()) => printLine(s"Wrote shard report ${context.destination}").map(_ => true)
    }
  }

  private[run] def validate(reports: List[ShardReport]): Either[String, ShardReport] =
    reports match {
      case Nil        => Left("Supply at least one shard report.")
      case first :: _ =>
        def identity(report: ShardReport): ShardReport =
          report.copy(shardIndex = 0, elapsedMillis = 0, mutants = Nil)

        val count = first.shardCount
        if (first.schemaVersion != schemaVersion)
          Left(s"Unsupported shard report schema ${first.schemaVersion}.")
        else if (
          count < 1 || first.totalMutants < 0 ||
          first.minimum.exists(value => !value.isFinite || value < 0 || value > 100)
        )
          Left("Invalid shard metadata.")
        else if (reports.exists(report => identity(report) != identity(first)))
          Left(
            "Shard reports have different revisions, configurations, versions, seeds or manifests."
          )
        else if (
          reports.size != count || reports.map(_.shardIndex).toSet.size != count ||
          reports.exists(report => report.shardIndex < 1 || report.shardIndex > count)
        )
          Left("Missing, duplicate or invalid shard indices.")
        else {
          val entries = reports.flatMap(_.mutants)
          if (
            reports.exists(report =>
              report.elapsedMillis < 0 || report.mutants.exists { mutant =>
                mutant.id < 1 || mutant.id > first.totalMutants ||
                !belongsTo(mutant.id, report.shardIndex, count) ||
                (if (mutant.status == "untested") mutant.durationMillis.nonEmpty
                 else
                   ReportedMutant.toResult(mutant.status).isEmpty ||
                   !mutant.durationMillis.exists(_ >= 0))
              }
            )
          )
            Left("A shard contains invalid mutant results.")
          else if (
            entries.size != first.totalMutants || entries.map(_.id).toSet.size != entries.size
          )
            Left("Missing or duplicate mutant results.")
          else
            Right(first.copy(elapsedMillis = reports.map(_.elapsedMillis).sum, mutants = entries))
        }
    }

  def aggregate(paths: List[String]): Instruction[ExitCode] = {
    def read(paths: List[String], reports: List[ShardReport]): Instruction[ExitCode] = paths match {
      case path :: rest =>
        readFile(os.Path(path, os.pwd)).flatMap {
          case Left(error) =>
            printErrorLine(s"Could not read shard report $path: $error").map(_ => ExitCode.failure)
          case Right(data) =>
            data.fromJson[ShardReport] match {
              case Left(error) =>
                printErrorLine(s"Invalid shard report $path: $error").map(_ => ExitCode.failure)
              case Right(report) => read(rest, report :: reports)
            }
        }
      case Nil =>
        validate(reports) match {
          case Left(error) => printErrorLine(error).map(_ => ExitCode.failure)
          case Right(report) if report.totalMutants == 0 =>
            printLine("No mutants to score.").map(_ =>
              if (report.minimum.isEmpty) ExitCode.success else ExitCode.failure
            )
          case Right(report) =>
            val results =
              report.mutants.flatMap(m => ReportedMutant.toResult(m.status).map(m.id -> _))
            val options = OptionsConfig.default.copy(
              failOnMinimum = report.minimum.nonEmpty,
              mutationMinimum = report.minimum.getOrElse(0.0)
            )
            ConsoleReporter
              .reportMutationResult(results, report.elapsedMillis, report.totalMutants, options)
              .map(ok => if (ok) ExitCode.success else ExitCode.failure)
        }
    }

    read(paths, Nil)
  }
}
