package lmcoursier

import lmcoursier.syntax._
import org.scalatest.propspec.AnyPropSpec

/** User-Agent of the requests downloading artifacts, after the resolution */
class ArtifactsUserAgentSpec extends AnyPropSpec {

  import UserAgentSpec._

  private val customAgent = s"${CoursierDependencyResolution.coursierUserAgent} sbt/1.99 (+https://www.scala-sbt.org/)"

  private val dir = "/maven/org/example/bar/1.0/"

  private val pom =
    """<?xml version="1.0" encoding="UTF-8"?>
      |<project>
      |  <modelVersion>4.0.0</modelVersion>
      |  <groupId>org.example</groupId>
      |  <artifactId>bar</artifactId>
      |  <version>1.0</version>
      |</project>
      |""".stripMargin

  private def repo(method: String, path: String): (Int, String) =
    path.stripPrefix(dir) match {
      case "bar-1.0.pom" => (200, pom)
      case "bar-1.0.jar" | "bar-1.0-sources.jar" => (200, "not really a JAR")
      case _ => (404, "")
    }

  private def requests(conf: CoursierConfiguration): Seq[Request] = {
    val (res, requests0) = withServer(repo) { baseUrl =>
      update(CoursierDependencyResolution(configuration(conf, baseUrl)))
    }
    assert(res.isRight, res.left.toOption.map(_.resolveException.getMessage).getOrElse(""))
    requests0
  }

  private def jarGets(requests: Seq[Request]): Seq[String] =
    requests.filter(r => r.method == "GET" && r.path.endsWith(".jar")).map(_.path.stripPrefix(dir))

  property("artifact downloads send the configured user agent") {
    val requests0 = requests(CoursierConfiguration().withUserAgent(customAgent))
    assert(jarGets(requests0) == Seq("bar-1.0.jar"))
    assert(requests0.forall(_.userAgent == customAgent))
  }

  property("artifact downloads send the default user agent") {
    val requests0 = requests(CoursierConfiguration())
    assert(jarGets(requests0) == Seq("bar-1.0.jar"))
    assert(requests0.forall(_.userAgent == CoursierDependencyResolution.defaultUserAgent))
  }

  property("classifier downloads send the configured user agent") {
    val requests0 = requests(
      CoursierConfiguration()
        .withUserAgent(customAgent)
        .withHasClassifiers(true)
        .withClassifiers(Vector("sources"))
    )
    assert(jarGets(requests0).contains("bar-1.0-sources.jar"))
    assert(requests0.forall(_.userAgent == customAgent))
  }

  property("sbt classifier downloads send the configured user agent") {
    val requests0 = requests(
      CoursierConfiguration()
        .withUserAgent(customAgent)
        .withHasClassifiers(true)
        .withClassifiers(Vector("sources"))
        .withSbtClassifiers(true)
    )
    assert(jarGets(requests0).contains("bar-1.0-sources.jar"))
    assert(requests0.forall(_.userAgent == customAgent))
  }
}
