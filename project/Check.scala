import java.io.{ByteArrayOutputStream, File, InputStream}
import java.util.zip.ZipFile

import org.objectweb.asm.ClassReader

import scala.collection.JavaConverters._

object Check {

  def onlyNamespace(ns: String, jar: File, ignoreFiles: Set[String] = Set.empty): Unit = {
    val zf = new ZipFile(jar)
    try {
      val unrecognized = zf.entries()
        .asScala
        .map(_.getName)
        .filter { n =>
          !n.startsWith("META-INF/") && !n.startsWith(ns + "/") &&
          n != "reflect.properties" && // scala-reflect adds that
          !ignoreFiles(n)
        }
        .toVector
        .sorted
      for (u <- unrecognized)
        System.err.println(s"Unrecognized: $u")
      assert(unrecognized.isEmpty)
    } finally zf.close()
  }

  private def readAllBytes(is: InputStream): Array[Byte] = {
    val baos = new ByteArrayOutputStream()
    val buf = new Array[Byte](8192)
    var n = is.read(buf)
    while (n >= 0) {
      baos.write(buf, 0, n)
      n = is.read(buf)
    }
    baos.toByteArray
  }

  /** String constants of a class file (its `CONSTANT_String` constant pool entries) */
  private def stringConstants(classFile: Array[Byte]): Seq[String] = {
    val constantStringTag = 8 // CONSTANT_String, see JVMS 4.4
    val reader = new ClassReader(classFile)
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

  /**
   * Ensures no coursier system property was shaded.
   *
   * JarJar remaps string constants that look like class names, which would rename coursier system
   * properties like `coursier.http.agent` too, see
   * [[https://github.com/coursier/interface/issues/477]]. Those are meant to be kept as is by the
   * identity rules built from `m2-repo/coursier-properties.txt` (exported from coursier's
   * `CoursierProperties.scala` by `scripts/publish-local-coursier.sh`).
   */
  def noShadedProperties(jar: File, shadedPrefix: String = "lmcoursier.internal.shaded."): Unit = {
    val prefix = shadedPrefix.stripSuffix(".") + "."
    val escapedPrefix = java.util.regex.Pattern.quote(prefix)
    // Property names have lowercase-starting segments after `coursier.` (class/member references
    // in shaded macros/reflection have an uppercase segment or name a `.class` / `package$.class`).
    val propertyLike = s"${escapedPrefix}coursier(\\.[a-z][A-Za-z0-9_-]*)+".r
    val zf = new ZipFile(jar)
    val shaded =
      try {
        val entries = zf.entries().asScala.toVector
        val classNames = entries.iterator.collect {
          case ent if ent.getName.endsWith(".class") =>
            val dotted = ent.getName.stripSuffix(".class").replace('/', '.')
            if (dotted.endsWith("$")) dotted.dropRight(1) else dotted
        }.toSet
        entries.iterator
          .filter(_.getName.endsWith(".class"))
          .flatMap { ent =>
            val is = zf.getInputStream(ent)
            val bytes =
              try readAllBytes(is)
              finally is.close()
            stringConstants(bytes)
          }
          .collect { case s @ propertyLike(_*) if !classNames.contains(s) => s }
          .toVector
          .distinct
          .sorted
      } finally zf.close()
    for (s <- shaded)
      System.err.println(
        s"Shaded coursier system property: $s " +
          s"(add ${s.stripPrefix(prefix)} to CoursierProperties.list in coursier if it is one)"
      )
    assert(shaded.isEmpty, s"Found shaded coursier system properties: ${shaded.mkString(", ")}")
  }

}
