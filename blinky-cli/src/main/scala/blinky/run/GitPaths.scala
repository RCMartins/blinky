package blinky.run

import os.{Path, RelPath}

private[run] object GitPaths {
  def mergeBase(ref: String): Seq[String] =
    Seq("merge-base", "--", "HEAD", ref)

  def changedFiles(base: String): Seq[String] =
    // For renames, --name-only reports the destination. Exclude deleted paths.
    Seq(
      "--no-pager",
      "diff",
      "--name-only",
      "-z",
      "--find-renames",
      "--diff-filter=ACMRT",
      base,
      "--"
    )

  val projectFiles: Seq[String] =
    Seq("ls-files", "-z", "--others", "--exclude-standard", "--cached")

  def decode(output: String): Seq[RelPath] =
    output.split(0.toChar).iterator.filter(_.nonEmpty).map(RelPath(_)).toList

  def mutationCandidates(output: String, checkoutRoot: Path, projectPath: Path): Seq[String] =
    decode(output).iterator
      .map(checkoutRoot / _)
      .filter(path => path.startsWith(projectPath) && (path.ext == "scala" || path.ext == "sbt"))
      .map(_.toString)
      .toList
}
