import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scala.collection.JavaConverters._

object CoursierProperties {

  /**
   * Coursier system properties that shouldn't be shaded.
   *
   * JarJar remaps string constants that look like class names, so that these would be renamed to
   * `lmcoursier.internal.shaded.coursier.…` without specific rules, see
   * [[https://github.com/coursier/interface/issues/477]].
   *
   * Read from `m2-repo/coursier-properties.txt`, which `scripts/publish-local-coursier.sh` exports
   * from coursier's own build (`mill-build/src/coursierbuild/CoursierProperties.scala`).
   */
  def load(baseDirectory: File): Seq[String] = {
    val file = new File(new File(baseDirectory, "m2-repo"), "coursier-properties.txt")
    if (!file.isFile)
      sys.error(
        s"Missing $file. Run scripts/publish-local-coursier.sh to build coursier locally and export its property list."
      )
    val props = Files.readAllLines(file.toPath, StandardCharsets.UTF_8)
      .asScala
      .map(_.trim)
      .filter(line => line.nonEmpty && !line.startsWith("#"))
      .toVector
    if (props.isEmpty)
      sys.error(s"No properties found in $file")
    props
  }

}
