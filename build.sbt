ThisBuild / scalaVersion := "3.10.0"

lazy val root = (project in file("."))
  .settings(
    name := "jvm-chess-engine",
    assembly / assemblyJarName := "jvm-chess-engine.jar",
    assembly / assemblyOutputPath := target.value / "jvm-chess-engine.jar",
    libraryDependencies += "org.scalameta" %% "munit" % "1.3.6" % Test
  )

lazy val native = (project in file("native"))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "scala-native-chess-engine",
    Compile / unmanagedSourceDirectories += baseDirectory.value.getParentFile / "src" / "main" / "scala",
    Compile / mainClass := Some("ucichess.ucichess"),
    Compile / crossTarget := (LocalRootProject / target).value
  )
