package lmcoursier

import java.net.URL

import coursier.cache.FileCache
import lmcoursier.definitions.{Module, ModuleName, Organization}
import lmcoursier.internal.TemporaryInMemoryRepository
import lmcoursier.syntax._
import org.scalatest.propspec.AnyPropSpec

/** User-Agent of the requests for fallback dependencies (`from` URLs) */
class FallbackUserAgentSpec extends AnyPropSpec {

  import UserAgentSpec._

  private val customAgent = s"${CoursierDependencyResolution.coursierUserAgent} sbt/1.99 (+https://www.scala-sbt.org/)"

  private val jarPath = "/files/bar-1.0.jar"

  // like GitHub release URLs, answers GET but not HEAD
  private def noHead(method: String, path: String): (Int, String) =
    if (path == jarPath) {
      if (method == "HEAD") (403, "")
      else (200, "not really a JAR")
    } else
      (404, "")

  private def headOk(method: String, path: String): (Int, String) =
    if (path == jarPath) (200, "not really a JAR")
    else (404, "")

  property("HEAD without a cache sends the default user agent") {
    val (exists, requests) = withServer(headOk) { baseUrl =>
      TemporaryInMemoryRepository.exists(new URL(baseUrl + jarPath), localArtifactsShouldBeCached = false)
    }
    assert(exists)
    assert(requests.map(_.method) == Seq("HEAD"))
    assert(requests.forall(_.userAgent == CoursierDependencyResolution.defaultUserAgent))
  }

  property("GET retry without a cache sends the default user agent") {
    val (exists, requests) = withServer(noHead) { baseUrl =>
      TemporaryInMemoryRepository.exists(new URL(baseUrl + jarPath), localArtifactsShouldBeCached = false)
    }
    assert(exists)
    assert(requests.map(_.method) == Seq("HEAD", "GET"))
    assert(requests.forall(_.userAgent == CoursierDependencyResolution.defaultUserAgent))
  }

  property("GET retry with a cache sends the cache's user agent") {
    val (exists, requests) = withServer(noHead) { baseUrl =>
      TemporaryInMemoryRepository.exists(
        new URL(baseUrl + jarPath),
        localArtifactsShouldBeCached = false,
        Some(FileCache().withUserAgent(customAgent).asInstanceOf[FileCache[Nothing]])
      )
    }
    assert(exists)
    assert(requests.map(_.method) == Seq("HEAD", "GET"))
    assert(requests.forall(_.userAgent == customAgent))
  }

  property("sbt.http.agent is sent without a cache") {
    val agent = "Custom-Sbt/1.2 (+https://example.org/)"
    val (_, requests) = withProperty("sbt.http.agent", agent) {
      withServer(noHead) { baseUrl =>
        TemporaryInMemoryRepository.exists(new URL(baseUrl + jarPath), localArtifactsShouldBeCached = false)
      }
    }
    assert(requests.map(_.method) == Seq("HEAD", "GET"))
    assert(requests.forall(_.userAgent == agent))
  }

  property("fallback dependencies send the configured user agent") {
    val (res, requests) = withServer(noHead) { baseUrl =>
      val fallback = FallbackDependency(
        Module(Organization("org.example"), ModuleName("bar"), Map()),
        "1.0",
        new URL(baseUrl + jarPath),
        changing = false
      )
      val conf = configuration(CoursierConfiguration().withUserAgent(customAgent), baseUrl)
        .withFallbackDependencies(Vector(fallback))
      update(CoursierDependencyResolution(conf))
    }
    assert(res.isRight)
    // the HEAD and GET checking the URL, and the cache downloading the JAR
    assert(requests.count(r => r.path == jarPath && r.method == "GET") == 2)
    assert(requests.forall(_.userAgent == customAgent))
  }
}
