package blinky.run

import blinky.run.external.OSExternalCalls
import zio.ZIO
import zio.test._

object GitPathsTest extends ZIOSpecDefault {
  def spec =
    suite("GitPaths")(
      test("select files changed since the merge base using working tree contents") {
        ZIO.attemptBlocking {
          val repo = os.temp.dir()
          try {
            def git(args: Seq[String]): String =
              OSExternalCalls
                .runResult(
                  "git",
                  Seq(
                    "-c",
                    "user.name=Blinky Tests",
                    "-c",
                    "user.email=blinky@example.invalid"
                  ) ++ args,
                  Map.empty,
                  repo
                )
                .fold(error => throw error, identity)

            val src = repo / "project" / "src"
            os.makeDir.all(src)
            git(Seq("init", "--initial-branch=main"))
            os.write(src / "original.scala", "object Renamed\n")
            os.write(src / "deleted.scala", "object Deleted\n")
            os.write(src / "local.scala", "object Local\n")
            os.write(src / "staged.scala", "object Staged\n")
            os.write(src / "mainOnly.scala", "object MainOnly\n")
            git(Seq("add", "."))
            git(Seq("commit", "-m", "Shared ancestor"))
            val ancestor = git(Seq("rev-parse", "HEAD"))
            git(Seq("branch", "feature"))
            os.write.append(src / "mainOnly.scala", "// main only\n")
            git(Seq("commit", "-am", "Advance main"))

            git(Seq("checkout", "feature"))
            val renamed = "renamed with spaces.scala"
            val newFile = " leading and\nnewline.scala"
            git(Seq("mv", "project/src/original.scala", s"project/src/$renamed"))
            os.remove(src / "deleted.scala")
            os.write(src / newFile, "object NewFile\n")
            os.write(repo / " outside.scala", "object Outside\n")
            git(Seq("add", "."))
            git(Seq("commit", "-m", "Change feature files"))
            os.write.append(src / "staged.scala", "// staged\n")
            git(Seq("add", "project/src/staged.scala"))
            os.write.append(src / "local.scala", "// unstaged\n")
            os.write(src / "untracked.scala", "object Untracked\n")

            val base = git(GitPaths.mergeBase("main"))
            val changed = git(GitPaths.changedFiles(base))
            val candidates = GitPaths.mutationCandidates(changed, repo, repo / "project")
            val copied =
              GitPaths.decode(git(GitPaths.projectFiles)).map(_.toString).toSet
            val expected = Set(renamed, newFile, "local.scala", "staged.scala")
              .map(name => (src / name).toString)

            assertTrue(
              base == ancestor,
              candidates.toSet == expected,
              GitPaths.decode(changed).contains(os.RelPath(" outside.scala")),
              copied.contains(" outside.scala"),
              copied.contains(s"project/src/$newFile"),
              copied.contains("project/src/untracked.scala")
            )
          } finally os.remove.all(repo)
        }
      }
    )
}
