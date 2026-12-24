---
id: maintenance
title: Project Maintenance
sidebar_label: Project Maintenance
---

To run the tests locally, use `sbt test`.
Sometimes it's necessary to run `sbt` with more memory available, use `sbt -J-Xmx3G test` instead.

To debug an arbitrary expression, run on an ammonite shell with `amm --thin` command
```scala
import $ivy.`org.scalameta::scalameta:4.7.8`, scala.meta._
"""List("a", "b", "c").reduceOption(_ + _)""".parse[Term].get.structure // prints the AST structure
show("""List("a", "b", "c").reduceOption(_ + _)""".parse[Term].get, 60) // prints the AST in a more readable format
```
This will print the AST of the expression, which you can then use to figure out
what's the expected match pattern.

To use a snapshot version of `scalameta` use:
```scala
interp.repositories() ++= Seq(
  coursierapi.MavenRepository.of("https://oss.sonatype.org/content/repositories/snapshots/")
)
import $ivy.`org.scalameta::scalameta:4.7.8+11-00bc83ad-SNAPSHOT`, scala.meta._
```

## Publishing Blinky

The Release workflow runs `sbt ci-release` on pushes to `main` and on tags.
Let sbt-ci-release select the Central Portal snapshot repository and stage
tagged releases locally for upload.

Use a [Central Portal user token](https://central.sonatype.org/publish/generate-portal-token/)
for an account with publishing access to `com.github.rcmartins`. Store the token's
username and password in the GitHub Actions secrets `SONATYPE_USERNAME` and
`SONATYPE_PASSWORD`. Update both secrets together when rotating the token.

## Profiling mutation runs

Run the semantic fixtures with timing enabled from the repository root.

```sh
sbt -Dblinky.profile=true 'tests/testOnly fix.RuleSuite' 2>&1 | tee profile.log
awk '/blinky[.]profile discoveryNs=/ {
  for (i=1; i<=NF; i++) {
    split($i, field, "=")
    totals[field[1]] += field[2]
  }
} END { print totals["discoveryNs"]/1e6, totals["diffNs"]/1e6, totals["mutants"] }' profile.log
```

The three totals are discovery milliseconds, diff milliseconds and selected mutants.
Discovery covers the tree walk and candidate generation before selection. Diff time covers
only hunk rendering for requested manifests. Neither includes patch construction, JSON
writes or starting Scalafix. The first file can include class loading. Compare runs with
the same JVM, fixtures and cache state. Leave profiling disabled for normal runs.

To isolate sbt overhead, copy the contents of `ci-tests/examples/default` and
`ci-tests/examples/example11` into one temporary directory. In that directory run
`sbt Test/compile` once, then run `time sbt test` three times as separate processes.
Compare elapsed time with ScalaTest's suite duration and sbt's task time. The difference
includes loading the build and JVM shutdown. These unchanged tests measure a control
case, not mutant outcomes.

### Findings for #734

On a two-CPU Linux executor with Java 21, the semantic suite produced 44 file
samples and 294 selected mutants. Discovery took 1.29 s in total. Only three
fixtures requested manifests, so the 87 ms of rendering covers 14 hunks.
This single run includes warm-up. In a separate warmed [diff benchmark](https://github.com/RCMartins/blinky/pull/739)
on those 14 mutants, median time per hunk fell from 16.45 ms with Git and
temporary files to 14.52 µs in process.

The three unchanged sbt 1.11.7 launches took 60.7, 60.7 and 49.9 s. The corresponding
sbt tasks took 13, 11 and 6 s, including 3.9, 2.2 and 1.6 s in ScalaTest. The executor
was shared with the semantic build. These figures include contention and cannot
predict savings on CI.

In the [example11 CI run](https://github.com/RCMartins/blinky/actions/runs/49296317615/job/151676562587),
sbt reported 3 s for SemanticDB compilation and 1 s for instrumented compilation.
Four mutant runs took 23.8 s of wall time. The compile task times exclude launcher
overhead, so these numbers cannot be added to estimate end-to-end time.

Benchmark a persistent sbt session before narrowing the test suite. Compare it
with separate launches on the same executor and revision. Each mutant needs an
isolated test process because the instrumented code reads environment variables.
Verify identical outcomes in shuffled order and after a timeout, including a
baseline run with no mutation active.
