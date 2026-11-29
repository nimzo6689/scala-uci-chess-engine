import scala.scalanative.build.*

ThisBuild / scalaVersion := "3.10.1"

val catsVersion = "2.13.0"

def vendoredChessSources(root: File): Seq[File] = Seq(
  root / "third_party" / "scalalib" / "core" / "src" / "main" / "scala",
  root / "third_party" / "scalalib" / "model" / "src" / "main" / "scala",
  root / "third_party" / "scalachess" / "core" / "src" / "main" / "scala"
)

// scalachess 本体は Native 向けに公開されていない。
// third_party のソースを JVM / Scala Native の各プロジェクトで直接コンパイルする。
val scalachessJvmDependencies = Seq(
  "org.typelevel" %% "cats-core" % catsVersion,
  "org.typelevel" %% "alleycats-core" % catsVersion,
  "org.typelevel" %% "cats-parse" % "1.1.0",
  "dev.optics" %% "monocle-core" % "3.3.0",
  "org.typelevel" %% "kittens" % "3.5.0",
  "com.lihaoyi" %% "pprint" % "0.9.6"
)

lazy val root = (project in file("."))
  .settings(
    name := "jvm-chess-engine",
    Compile / unmanagedSourceDirectories ++= vendoredChessSources(baseDirectory.value),
    scalacOptions ++= Seq(
      "-language:postfixOps",
      "-opt",
      "-opt-inline:**"
    ),
    Compile / mainClass := Some("ucichess.ucichess"),
    Compile / run / fork := true,
    Compile / run / javaOptions ++= Seq(
      "-Xms256m",
      "-Xmx1g",
      "-XX:+UseParallelGC",
      "-XX:+AlwaysPreTouch"
    ),
    assembly / mainClass := Some("ucichess.ucichess"),
    assembly / assemblyOption := (assembly / assemblyOption).value.withPrependShellScript(
      Some(
        Seq(
          "#!/usr/bin/env sh",
          // GUI アプリ（En Croissant 等）から起動されると mise/conda 等のツールチェーンが
          // PATH に含まれないことがある。mise が管理する Java のパスを明示的に追加する。
          """export PATH="/home/nimzo/.local/share/mise/installs/java/temurin-21/bin:$PATH"""",
          """exec java -Xms256m -Xmx1g -XX:+UseParallelGC -XX:+AlwaysPreTouch $JAVA_OPTS -jar "$0" "$@""""
        )
      )
    ),
    assembly / assemblyJarName := "jvm-chess-engine",
    assembly / assemblyOutputPath := target.value / "jvm-chess-engine",
    libraryDependencies ++= scalachessJvmDependencies,
    libraryDependencies += "org.scalameta" %% "munit" % "1.3.6" % Test
  )

lazy val native = (project in file("native"))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "scala-native-chess-engine",
    Compile / unmanagedSourceDirectories ++= vendoredChessSources(baseDirectory.value.getParentFile),
    Compile / unmanagedSourceDirectories += baseDirectory.value.getParentFile / "src" / "main" / "scala",
    Compile / unmanagedSourceDirectories += baseDirectory.value / "src" / "main" / "scala",
    // src/main/scala/ucichess/Platform.scala は JVM 専用。
    // native/src/main/scala/ucichess/Platform.scala を使わせるため、共有ソース側を除外する。
    Compile / unmanagedSources / excludeFilter :=
      new FileFilter {
        val nativeSrc = (baseDirectory.value / "src").getCanonicalPath
        val sep = java.io.File.separator
        def accept(f: java.io.File): Boolean = {
          val path = f.getCanonicalPath
          path.endsWith(sep + "ucichess" + sep + "Platform.scala") &&
            !path.startsWith(nativeSrc)
        }
      },
    scalacOptions += "-language:postfixOps",
    Compile / mainClass := Some("ucichess.ucichess"),
    Compile / crossTarget := (LocalRootProject / target).value,
    nativeConfig ~= { c =>
      c.withMode(Mode.releaseFull)
        .withLTO(LTO.thin)
        .withOptimize(true)
        .withCompileOptions(c.compileOptions :+ "-march=native")
    },
    libraryDependencies ++= Seq(
      "org.typelevel" %%% "cats-core" % catsVersion,
      "org.typelevel" %%% "alleycats-core" % catsVersion,
      "org.typelevel" %%% "cats-parse" % "1.1.0",
      "dev.optics" %%% "monocle-core" % "3.3.0",
      "org.typelevel" %%% "kittens" % "3.5.0",
      "com.lihaoyi" %%% "pprint" % "0.9.6"
    )
  )
