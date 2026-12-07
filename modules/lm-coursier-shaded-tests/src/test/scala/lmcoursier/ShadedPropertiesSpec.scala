package lmcoursier

import java.io.{BufferedReader, File, InputStream, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.jar.JarFile

import org.objectweb.asm.ClassReader
import org.scalatest.propspec.AnyPropSpec

import scala.collection.JavaConverters._
import scala.util.matching.Regex

class ShadedPropertiesSpec extends AnyPropSpec {

  private val ShadedPrefix = "lmcoursier.internal.shaded."
  private val MultiReleasePrefix: Regex = """^META-INF/versions/\d+/""".r

  private def shadedJarFile: File = {
    val path = sys.props.getOrElse(
      "lmcoursier.shaded.jar",
      fail("lmcoursier.shaded.jar system property is not set")
    )
    val file = new File(path)
    assert(file.isFile && file.getName.endsWith(".jar"), s"Shaded JAR does not exist: $file")
    file
  }

  private def shadedRuntimeClasspath: String = {
    val path = sys.props.getOrElse(
      "lmcoursier.shaded.classpath.file",
      fail("lmcoursier.shaded.classpath.file system property is not set")
    )
    new String(Files.readAllBytes(new File(path).toPath), StandardCharsets.UTF_8).trim
  }

  private def readConstantPoolStrings(is: InputStream): Seq[String] = {
    val constantStringTag = 8 // CONSTANT_String, see JVMS 4.4
    val reader = new ClassReader(is)
    val buffer = Array.ofDim[Char](reader.getMaxStringLength)
    (1 until reader.getItemCount).flatMap { idx =>
      val offset = reader.getItem(idx)
      // CONSTANT_Long / CONSTANT_Double take two constant pool entries, the second one has a zero offset
      if (offset > 0 && reader.readByte(offset - 1) == constantStringTag)
        Seq(reader.readUTF8(offset, buffer))
      else
        Nil
    }
  }

  private def scanShadedJarStrings(): (Set[String], Map[String, Set[String]]) = {
    val jarFile = new JarFile(shadedJarFile)
    try {
      val entries = jarFile.entries().asScala.toVector
      val classNames = entries.iterator.flatMap { entry =>
        val name = entry.getName
        if (!name.endsWith(".class")) Iterator.empty
        else {
          val base = MultiReleasePrefix.replaceFirstIn(name, "").stripSuffix(".class")
          val dotted = base.replace('/', '.')
          val noDollar = if (dotted.endsWith("$")) Iterator(dotted.dropRight(1)) else Iterator.empty
          val nestedDotted = if (dotted.contains('$')) Iterator(dotted.replace('$', '.')) else Iterator.empty
          Iterator(dotted) ++ noDollar ++ nestedDotted
        }
      }.toSet

      val stringsByClass = entries.iterator.collect {
        case entry if entry.getName.endsWith(".class") =>
          val is = jarFile.getInputStream(entry)
          val strings =
            try readConstantPoolStrings(is).toSet
            finally is.close()
          entry.getName -> strings
      }.toMap

      (classNames, stringsByClass)
    } finally jarFile.close()
  }

  private def runProbe(
    sysProps: Seq[(String, String)],
    unsetEnv: Seq[String],
    mode: String
  ): String = {
    val binDir = new File(sys.props("java.home"), "bin")
    val javaExe = new File(binDir, "java.exe")
    val javaBin = (if (javaExe.isFile) javaExe else new File(binDir, "java")).getAbsolutePath
    val cmd = Seq(javaBin, "-Xverify:all", "-cp", shadedRuntimeClasspath) ++
      sysProps.map { case (k, v) => s"-D$k=$v" } ++
      Seq(
        s"-Dlmcoursier.expected.jar=${shadedJarFile.getCanonicalPath}",
        "lmcoursier.ShadedPropertiesProbe",
        mode
      )
    val pb = new ProcessBuilder(cmd.asJava)
    pb.redirectErrorStream(true)
    for (envName <- unsetEnv)
      pb.environment().remove(envName)
    val proc = pb.start()
    val output = new StringBuilder
    val reader = new BufferedReader(new InputStreamReader(proc.getInputStream, StandardCharsets.UTF_8))
    try {
      var line = reader.readLine()
      while (line != null) {
        if (output.nonEmpty) output.append('\n')
        output.append(line)
        line = reader.readLine()
      }
    } finally reader.close()
    val exitCode = proc.waitFor()
    assert(exitCode == 0, s"Probe ($mode) failed with exit code $exitCode:\n$output")
    output.toString
  }

  property("neither lm-coursier nor coursier is on the test runner classpath") {
    intercept[ClassNotFoundException] {
      Class.forName("lmcoursier.CoursierDependencyResolution")
    }
    intercept[ClassNotFoundException] {
      Class.forName("coursier.cache.CacheUrl")
    }
  }

  property("coursier system properties are unshaded in the shaded JAR") {
    val (classNames, stringsByClass) = scanShadedJarStrings()
    val allStrings = stringsByClass.values.flatten.toSet

    val expectedProperties = Seq(
      "coursier.http.agent",
      "coursier.http.debug",
      "coursier.http.maxRedirects",
      "coursier.cache",
      "coursier.archive.cache",
      "coursier.credentials",
      "coursier.mirrors",
      "coursier.mirrors.extra",
      "coursier.maven-settings",
      "coursier.ttl",
      "coursier.jni",
      "coursier.jniutils.dll-dir",
      "coursier.directories.xdg-debug"
    )
    for (prop <- expectedProperties)
      assert(allStrings.contains(prop), s"Expected unshaded property '$prop' in shaded JAR")

    val stillShadedProps = for {
      (cls, strings) <- stringsByClass.toSeq.sortBy(_._1)
      s <- strings.toSeq.sorted
      if s.startsWith(ShadedPrefix) && !classNames.contains(s)
      rest = s.substring(ShadedPrefix.length)
      segments = rest.split("\\.", -1)
      if segments.length >= 2 && segments.forall(seg => seg.nonEmpty && !seg.charAt(0).isUpper && !seg.contains('$'))
    } yield s"$cls: $s"

    assert(
      stillShadedProps.isEmpty,
      s"Found shaded system property strings remaining in JAR:\n${stillShadedProps.mkString("\n")}"
    )
  }

  property("shaded class references remain shaded in the shaded JAR") {
    val (_, stringsByClass) = scanShadedJarStrings()
    val allStrings = stringsByClass.values.flatten.toSet

    val expectedShadedClassRefs = Seq(
      "lmcoursier.internal.shaded.coursier.core.DependencySet",
      "lmcoursier.internal.shaded.coursier.util.shaded.org.jsoup.helper.RequestAuthHandler",
      "lmcoursier.internal.shaded.coursier.util.shaded.org.jsoup.helper.HttpClientExecutor"
    )
    for (ref <- expectedShadedClassRefs)
      assert(allStrings.contains(ref), s"Expected shaded class reference '$ref' to remain shaded in JAR")
  }

  property("coursier.http.agent is read at runtime from the shaded JAR") {
    val customAgent = "custom-shaded-agent/1.0"
    val output = runProbe(
      sysProps = Seq("coursier.http.agent" -> customAgent),
      unsetEnv = Nil,
      mode = "user-agent"
    )
    val lines = output.linesIterator.toVector
    assert(lines == Vector(customAgent, s"$customAgent sbt/1 (+https://www.scala-sbt.org/)"))
  }

  property("coursier.cache is read at runtime from the shaded JAR") {
    val tmpCache = Files.createTempDirectory("lm-coursier-shaded-cache").toFile
    try {
      val output = runProbe(
        sysProps = Seq("coursier.cache" -> tmpCache.getAbsolutePath),
        unsetEnv = Seq("COURSIER_CACHE"),
        mode = "cache"
      )
      assert(new File(output.trim).getCanonicalFile == tmpCache.getCanonicalFile)
    } finally tmpCache.delete()
  }

}
