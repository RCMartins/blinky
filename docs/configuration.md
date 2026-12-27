---
id: configuration
title: Configuration
sidebar_label: Configuration
---

Blinky reads configuration from a file `.blinky.conf`, usually in the root directly of your project.
Configuration uses [HOCON](https://github.com/lightbend/config/blob/master/HOCON.md) syntax.

### projectPath (optional)
The path to the project. 

Default: `.` (current directory)

### filesToMutate (optional)
Files or directories (recursively visited) to apply mutations (used directly in scalafix --files= param).

Default: `src/main/scala`

### filesToExclude (optional)
Unix-style glob for files to exclude from being mutated by `filesToMutate` param.
The glob syntax is defined by [nio.FileSystem.getPathMatcher](https://docs.oracle.com/javase/8/docs/api/java/nio/file/FileSystem.html#getPathMatcher-java.lang.String-).
(Used directly in scalafix --exclude= param).

Default: `""`

### options (optional)
Advanced options to configure how _Blinky_ will run tests.

#### verbose
A boolean flag to show additional information useful for debugging.

Default: `false`

#### dryRun
Will not run the mutation tests, useful to check if everything is working without starting
to actually run the long and compute-intensive part of running the mutated tests.

Default: `false`

#### copyGitFolder
If set, _Blinky_ will copy the original `.git` folder to the temporary directory used
to run the tests.

Default: `false`

#### testRunner
Choose `bloop`, `sbt` or the experimental `sbt-persistent` runner.

For a single-project sbt 1.11.7 build using standard test tasks, try:

```hocon
options {
  testRunner = "sbt-persistent"
  compileCommand = "Test/compile"
  testCommand = "test"
}
```

Blinky installs a session command in its temporary copy of the build. After
instrumentation it keeps sbt running and forks a new test JVM for the baseline
and each mutant. A timeout discards the session and recompiles in a fresh one.
Session startup, recovery and baseline each have a ten-minute limit.
The run stops if sbt crashes or returns no suite results.

Use `sbt` for multi-project builds, custom commands, overridden test tasks or
custom test grouping. The prototype uses `Test / executeTests` directly and
does not run custom hooks attached to `test`. Compare outcomes with `sbt`
before using this runner to enforce a score threshold.

Default: `bloop`

#### compileCommand
Command used by _Blinky_ to do the first compile before starting to run the tests.
This is useful to calculate the time the first test takes without counting compiling.

If using Bloop, _Blinky_ will run: `bloop compile <compileCommand>`

If using SBT, _Blinky_ will run: `sbt <compileCommand>`

Default: `""`

#### testCommand
Command used by _Blinky_ to test the code in each run.

If using Bloop, _Blinky_ will run: `bloop test <testCommand>`

If using SBT, _Blinky_ will run: `sbt <testCommand>`

Default: `""`

#### maxRunningTime
Time budget for mutant tests after the baseline run. Each mutant gets at most the time remaining in this budget. Process cleanup and Bloop recovery may take additional time.

Default: `60 minutes`


#### testInOrder
Forces _Blinky_ to test each mutant in order, even if _Blinky_ estimates that
there is no time to test all mutants.

Default: `false`

#### timeoutFactor
see [timeout](#timeout).

Default: `1.5`

#### timeout

When _Blinky_ mutates code, it cannot determine whether a code mutation results
in an infinite loop (see [Halting problem](https://en.wikipedia.org/wiki/Halting_problem)).
In order to deal with mutants that create infinite loops, the test run is terminated 
after a certain period of time.
Blinky reports a timed-out mutant separately. It does not count it as killed.
This period is configurable with two settings: timeout and timeoutFactor.
Formula used:
```
timeoutForEachTest = netTime * timeoutFactor + timeout
```
`netTime` is calculated during the initial test run (when no mutants are active).

Default: `1 second`

timeoutForTestRun = netTime * timeoutFactor + timeout

#### mutationMinimum
Minimum mutation score to fail (only useful if failOnMinimum is `true`).
Value must be between 0 and 100. Can have one decimal place of precision.

The mutation score is `mutants killed / total mutants selected for the run`.
E.g. If we test `200` mutations and `90` are killed by the tests the mutation score will be `45.0`.

Default: `25.0`

#### failOnMinimum
Exits with a nonzero code if the score is below `mutationMinimum` or if any selected mutant timed out or was left untested. A runner error fails the run even when this option is disabled.

Default: `false`

#### onlyMutateDiff
Selects added, edited, and renamed files inside the project by comparing the working
tree with the merge base of `HEAD` and `mainBranch`. Staged and unstaged changes to
tracked files are included. Deleted and untracked files are excluded from mutation
selection. Untracked files that Git does not ignore may still be copied for the build.

Selection is file-level. Blinky can mutate unchanged lines within a selected file.

Default: false

#### mainBranch
Sets the main branch to compare against when using `onlyMutateDiff` option.

In CI, fetch the base ref and enough Git history to find the merge base.

Default: main

#### multiRun
Only test the mutants of the given index, 1 <= job-index <= amount-of-jobs

Run each shard from the same clean Git revision with the same Blinky version,
configuration, and base ref. Blinky sorts the manifest by project-relative
location and mutation content before assigning shards. Stable report IDs are
one-based ranks in that manifest. The numeric IDs printed in the console still
identify the switches in the instrumented source.

In separate CI jobs, write one JSON report per shard:

```sh
blinky .blinky.conf --multiRun 1/2 --report shard-1.json --seed 42
blinky .blinky.conf --multiRun 2/2 --report shard-2.json --seed 42
```

Upload the reports as CI artifacts, then download them in a final job and run:

```sh
blinky aggregate-reports shard-1.json shard-2.json
```

With a report enabled on a multi-shard run, `failOnMinimum` is enforced by
aggregation across the complete manifest. A runner error still fails its shard.
Configure the final job to run even when a shard fails so it can diagnose
missing artifacts. Without reports, the threshold still applies to each shard.

Reports include the revision, effective configuration, Blinky version, seed,
manifest digest, and the status, location, and elapsed time of each selected
mutant. Untested mutants are reported explicitly and have no duration.
Aggregation rejects missing or duplicate shards, invalid or missing mutant
records, and reports from different manifests or configurations.

`--report` writes to a new file relative to the invocation directory. Report
mode requires the full manifest and an actual run, so it cannot be combined
with `--mutant` or `--dryRun`. Use the same `--seed` on all jobs to reproduce
the execution order. Use `--testInOrder=true` to skip shuffling. The default seed
is `0`. Wall-clock timeouts and durations can still vary between machines.

Format: <job-index>/<amount-of-jobs>  
Default: 1/1

#### mutant
Only test the mutants within the given indices.

Format: number/number-number
E.g:
3
4-8
10,20,30,45-58

Default: 1-2147483647

### mutators (optional)
Configuration for applying the mutations.

#### enabled (optional)
List of mutators that will be enabled. Most mutators are in groups, the whole group can be enabled,
or just single mutators.

example:
```hocon
mutators {
  enabled = [ArithmeticOperators, LiteralStrings.EmptyToMutated]
}
``` 
This configuration will enable all mutators from `ArithmeticOperators` group and the mutator
`EmptyToMutated` from the group `LiteralStrings`.

Default value: `[all]` 

#### disabled (optional)
List of mutators that will be disabled, can be used together with `enabledMutators`.

example:
```hocon
mutators {
  disabled = [
    LiteralBooleans
    ArithmeticOperators.IntMulToDiv
    ScalaOptions.OrElse
  ]
}
```
This configuration will allow all mutators except `LiteralBooleans`, `ArithmeticOperators.IntMulToDiv` and `ScalaOptions.OrElse`.
 
Default value: `[]`

---

Example of a simple `.blinky.conf` file:
```hocon
projectPath = "."
filesToMutate = "src"
options = {
  testRunner = "sbt"
  compileCommand = "Test/compile"
  testCommand = "test"
}
```

Example of a more custom configured `.blinky.conf` file:
```hocon
projectPath = "."
filesToMutate = "blinky-core/src"
filesToExclude = "**/internal/*scala"
options = {
  copyGitFolder = true
  verbose = false
  dryRun = false
  testRunner = "sbt"
  compileCommand = "Test/compile"
  testCommand = "test"
  maxRunningTime = 40 minutes
  failOnMinimum = true
  mutationMinimum = 50
  onlyMutateDiff = true
  mainBranch = "master"
  timeout = 5 seconds
  timeoutFactor = 2.0
  mutant = "1-20,50,73"
}
mutators = {
  enabled = [
    ArithmeticOperators
    LiteralStrings.EmptyToMutated
    ScalaOptions
  ]
  disabled = [
    { ScalaOptions = [GetOrElse, Contains] }
  ]
}
```
