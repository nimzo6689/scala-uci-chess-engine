ThisBuild / scalaVersion := "3.10.0"

lazy val root = (project in file("."))
  .settings(
    name := "scala-demo",
    resolvers += "jitpack" at "https://jitpack.io",
    libraryDependencies += "com.github.lichess-org.scalachess" %% "scalachess" % "18.1.0"
  )
