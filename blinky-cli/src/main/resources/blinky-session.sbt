// One request at a time. Always derive settings from the original build so
// the previous mutant's environment never becomes part of the next run.
commands += Command.command("blinkySession") { initial =>
  val build = Project.extract(initial)
  val project = build.currentRef
  require(build.structure.allProjectRefs.size == 1, "Expected one project")
  val directory = file(sys.env("BLINKY_SESSION"))
  val request = directory / "request"
  while (directory.exists) {
    while (directory.exists && !request.exists) Thread.sleep(20)
    if (request.exists) {
      val id = IO.read(request).trim.toInt
      IO.delete(request)
      val outcome = if (id == -2) {
        build.runTask(project / Test / compile, initial)
        "Passed"
      } else {
        require(id >= 0)
        val mutation = if (id == 0) Map.empty[String, String] else Map(s"BLINKY_MUTATION_$id" -> "1")
        val configured = build.appendWithSession(Seq(
          project / Test / fork := true,
          project / Test / envVars ~= { env =>
            require(!env.keys.exists(_.startsWith("BLINKY_MUTATION_")), "Existing mutation variable")
            env ++ mutation
          }
        ), initial)
        Project.runTask(project / Test / executeTests, configured) match {
          case Some((_, Value(output))) if output.events.nonEmpty => output.overall.toString
          case _ => "Error"
        }
      }
      IO.write(directory / "pending", outcome)
      IO.move(directory / "pending", directory / "result")
    }
  }
  initial
}
