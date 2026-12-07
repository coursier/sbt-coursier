package lmcoursier

import java.io.File

object ShadedPropertiesProbe {

  def main(args: Array[String]): Unit = {
    try {
      Class.forName("coursier.cache.CacheUrl")
      sys.error("Unshaded coursier.cache.CacheUrl should not be on the probe classpath")
    } catch {
      case _: ClassNotFoundException => // expected
    }

    val loadedFrom = new File(
      classOf[CoursierDependencyResolution].getProtectionDomain.getCodeSource.getLocation.toURI
    ).getCanonicalPath
    val expectedJar = sys.props("lmcoursier.expected.jar")
    if (loadedFrom != expectedJar)
      sys.error(s"Expected CoursierDependencyResolution to load from $expectedJar, but loaded from $loadedFrom")

    args.headOption match {
      case Some("user-agent") =>
        println(CoursierDependencyResolution.coursierUserAgent)
        println(CoursierDependencyResolution.defaultUserAgent)
      case Some("cache") =>
        println(CoursierDependencyResolution.defaultCacheLocation.getAbsolutePath)
      case other =>
        sys.error(s"Unknown probe mode: $other")
    }
  }

}
