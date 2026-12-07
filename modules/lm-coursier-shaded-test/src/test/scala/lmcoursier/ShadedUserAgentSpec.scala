package lmcoursier

import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import lmcoursier.syntax._
import org.scalatest.propspec.AnyPropSpec
import sbt.librarymanagement._
import sbt.util.Logger

import scala.collection.JavaConverters._

/**
 * Checks the User-Agent override properties against lm-coursier-shaded, whose shading rewrites
 * the "coursier.http.agent" string constant in coursier into "lmcoursier.internal.shaded.coursier.http.agent".
 */
class ShadedUserAgentSpec extends AnyPropSpec {

  private val logger: Logger = new Logger {
    def log(level: sbt.util.Level.Value, message: => String): Unit = ()
    def success(message: => String): Unit = ()
    def trace(t: => Throwable): Unit = ()
  }

  private def withProperty[T](name: String, value: String)(f: => T): T = {
    val former = sys.props.get(name)
    sys.props(name) = value
    try f
    finally former match {
        case Some(v) => sys.props(name) = v
        case None => sys.props -= name
      }
  }

  private def requestUserAgents(conf: CoursierConfiguration): Seq[String] = {
    val agents = new ConcurrentLinkedQueue[String]
    val server = HttpServer.create(new InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/",
      (exchange: HttpExchange) => {
        agents.add(Option(exchange.getRequestHeaders.getFirst("User-Agent")).getOrElse(""))
        exchange.sendResponseHeaders(404, -1)
        exchange.close()
      }
    )
    server.start()
    try {
      val repo = MavenRepository("local-http", s"http://localhost:${server.getAddress.getPort}/maven")
      val depRes = CoursierDependencyResolution(
        conf
          .withResolvers(Vector(repo))
          .withAutoScalaLibrary(false)
          .withCache(Files.createTempDirectory("lm-coursier-shaded-user-agent").toFile)
      )
      val desc = ModuleDescriptorConfiguration(ModuleID("test", "foo", "1.0"), ModuleInfo("foo"))
        .withDependencies(Vector(ModuleID("org.example", "bar", "1.0").withConfigurations(Some("compile"))))
        .withConfigurations(Vector(Configuration.of("Compile", "compile")))
      depRes.update(depRes.moduleDescriptor(desc), UpdateConfiguration(), UnresolvedWarningConfiguration(), logger)
      agents.asScala.toList
    } finally server.stop(0)
  }

  property("runs against the shaded classes") {
    assert(
      classOf[CoursierDependencyResolution].getClassLoader.loadClass(
        "lmcoursier.internal.shaded.coursier.cache.FileCache"
      ) != null
    )
  }

  property("coursier.http.agent replaces coursier's token") {
    val agent = "Custom-Coursier/1.2 (+https://example.org/)"
    val agents = withProperty("coursier.http.agent", agent) {
      assert(CoursierDependencyResolution.coursierUserAgent == agent)
      requestUserAgents(CoursierConfiguration())
    }
    assert(agents.nonEmpty)
    assert(agents.forall(_ == s"$agent sbt/1 (+https://www.scala-sbt.org/)"))
  }

  property("lmcoursier.internal.shaded.coursier.http.agent still replaces coursier's token") {
    // the property sbt 1.x sets for now, as a workaround
    val agent = "Custom-Coursier/1.2 (+https://example.org/)"
    withProperty("lmcoursier.internal.shaded.coursier.http.agent", agent) {
      assert(CoursierDependencyResolution.coursierUserAgent == agent)
    }
  }

  property("coursier.http.agent wins over lmcoursier.internal.shaded.coursier.http.agent") {
    val agent = "Custom-Coursier/1.2 (+https://example.org/)"
    withProperty("lmcoursier.internal.shaded.coursier.http.agent", "Other/1.0") {
      withProperty("coursier.http.agent", agent) {
        assert(CoursierDependencyResolution.coursierUserAgent == agent)
      }
    }
  }

  property("sbt.http.agent replaces the whole user agent") {
    val agent = "Custom-Sbt/1.2 (+https://example.org/)"
    val agents = withProperty("sbt.http.agent", agent) {
      requestUserAgents(CoursierConfiguration().withUserAgent("Other/1.0"))
    }
    assert(agents.nonEmpty)
    assert(agents.forall(_ == agent))
  }

  property("coursier itself doesn't see coursier.http.agent in lm-coursier-shaded") {
    // documents why lm-coursier reads that property itself: if this starts failing, the shading
    // stopped rewriting the property name in coursier, and the workaround could go
    withProperty("coursier.http.agent", "Custom-Coursier/1.2 (+https://example.org/)") {
      assert(lmcoursier.internal.shaded.coursier.cache.LmCoursierUserAgent.coursierUserAgent.startsWith("Coursier/"))
    }
  }
}
