ThisBuild / scalaVersion := "3.3.7" // Scala 3 LTS
ThisBuild / organization := "com.example"
ThisBuild / version      := "0.1.0"

// Pekko ships on TWO independent version lines: the core actor/stream modules and
// the HTTP modules carry DIFFERENT numbers. They must each be internally consistent,
// and `pekko-stream` is pinned to the core line explicitly so the transitive copy
// dragged in by pekko-http is not evicted to a mismatched version (which would throw
// a version-check exception at ActorSystem startup, not at compile time).
val pekkoV     = "1.6.0" // core: actor-typed, stream, slf4j
val pekkoHttpV = "1.3.0" // http: pekko-http, pekko-http-spray-json

lazy val root = (project in file("."))
  .enablePlugins(BuildInfoPlugin)
  .settings(
    name := "account-ledger",
    scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked"),

    // ── BuildInfo: the single source of truth behind the Version object ──
    buildInfoKeys    := Seq[BuildInfoKey](name, version, scalaVersion, sbtVersion),
    buildInfoOptions += BuildInfoOption.BuildTime, // generates builtAtMillis / builtAtString
    buildInfoPackage := "com.example.ledger.build",
    buildInfoObject  := "BuildInfo",

    // Fork on run so daemon dispatcher threads + the JVM shutdown hook behave as in prod.
    run / fork := true,
    run / connectInput := true,

    libraryDependencies ++= Seq(
      // ── functional core (NO cats-effect) ──
      "org.typelevel"         %% "cats-core"                      % "2.13.0",
      // ── driven adapters ──
      "org.rocksdb"           %  "rocksdbjni"                     % "10.2.1",
      "io.micrometer"         %  "micrometer-core"                % "1.14.7",
      "io.micrometer"         %  "micrometer-registry-prometheus" % "1.14.7",
      // ── inbound HTTP adapter (Future-based, NOT http4s/cats-effect) ──
      "org.apache.pekko"      %% "pekko-actor-typed"              % pekkoV,
      "org.apache.pekko"      %% "pekko-stream"                   % pekkoV, // pin to core line
      "org.apache.pekko"      %% "pekko-slf4j"                    % pekkoV,
      "org.apache.pekko"      %% "pekko-http"                     % pekkoHttpV,
      "org.apache.pekko"      %% "pekko-http-spray-json"          % pekkoHttpV,
      // ── configuration (HOCON) ──
      "com.github.pureconfig" %% "pureconfig-core"                % "0.17.9",
      // ── logging + structured (JSON) observability ──
      "org.slf4j"             %  "slf4j-api"                      % "2.0.17",
      "ch.qos.logback"        %  "logback-classic"                % "1.5.18",
      "net.logstash.logback"  %  "logstash-logback-encoder"       % "8.1",
      // ── test ──
      "org.scalatest"         %% "scalatest"                      % "3.2.19" % Test,
      "org.scalamock"         %% "scalamock"                      % "7.3.2"  % Test,
    ),
  )
