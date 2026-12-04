package lmcoursier

import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import lmcoursier.internal.UserAgents
import lmcoursier.syntax._
import org.scalatest.propspec.AnyPropSpec
import sbt.librarymanagement._
import sbt.util.Logger

import scala.collection.JavaConverters._

object UserAgentSpec {

  final case class Request(method: String, path: String, userAgent: String)

  /**
   * Runs f against a local HTTP server, answering requests with respond (status code and body),
   * and returns what f returns, along with the requests the server got.
   */
  def withServer[T](respond: (String, String) => (Int, String))(f: String => T): (T, Seq[Request]) = {
    val requests = new ConcurrentLinkedQueue[Request]
    val server = HttpServer.create(new InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/",
      (exchange: HttpExchange) => {
        val method = exchange.getRequestMethod
        val path = exchange.getRequestURI.getPath
        requests.add(Request(method, path, Option(exchange.getRequestHeaders.getFirst("User-Agent")).getOrElse("")))
        val (status, body) = respond(method, path)
        val bytes = body.getBytes("UTF-8")
        if (status == 200 && method != "HEAD") {
          exchange.sendResponseHeaders(status, bytes.length.toLong)
          exchange.getResponseBody.write(bytes)
        } else
          exchange.sendResponseHeaders(status, -1)
        exchange.close()
      }
    )
    server.start()
    try {
      val res = f(s"http://localhost:${server.getAddress.getPort}")
      (res, requests.asScala.toList)
    } finally server.stop(0)
  }

  def notFound(method: String, path: String): (Int, String) =
    (404, "")

  def withProperty[T](name: String, value: String)(f: => T): T = {
    val former = sys.props.get(name)
    sys.props(name) = value
    try f
    finally former match {
        case Some(v) => sys.props(name) = v
        case None => sys.props -= name
      }
  }

  val logger: Logger = new Logger {
    def log(level: sbt.util.Level.Value, message: => String): Unit = ()
    def success(message: => String): Unit = ()
    def trace(t: => Throwable): Unit = ()
  }

  /** Configuration for a resolution against the Maven repository at baseUrl + "/maven" only. */
  def configuration(conf: CoursierConfiguration, baseUrl: String): CoursierConfiguration =
    conf
      .withResolvers(Vector(MavenRepository("local-http", s"$baseUrl/maven")))
      .withAutoScalaLibrary(false)
      .withCache(Files.createTempDirectory("lm-coursier-user-agent").toFile)

  /** Updates a module depending on org.example:bar:1.0 */
  def update(
    depRes: DependencyResolution,
    dependencies: Vector[ModuleID] = Vector(ModuleID("org.example", "bar", "1.0"))
  ): Either[UnresolvedWarning, UpdateReport] = {
    val desc = ModuleDescriptorConfiguration(ModuleID("test", "foo", "1.0"), ModuleInfo("foo"))
      .withDependencies(dependencies.map(_.withConfigurations(Some("compile"))))
      .withConfigurations(Vector(Configuration.of("Compile", "compile")))
    depRes.update(depRes.moduleDescriptor(desc), UpdateConfiguration(), UnresolvedWarningConfiguration(), logger)
  }
}

class UserAgentSpec extends AnyPropSpec {

  import UserAgentSpec._

  private def requestUserAgents(conf: CoursierConfiguration): Seq[String] =
    withServer(notFound) { baseUrl =>
      update(CoursierDependencyResolution(configuration(conf, baseUrl)))
    }._2.map(_.userAgent)

  private val customAgent = s"${CoursierDependencyResolution.coursierUserAgent} sbt/1.99 (+https://www.scala-sbt.org/)"

  property("custom user agent is sent to repositories") {
    val agents = requestUserAgents(CoursierConfiguration().withUserAgent(customAgent))
    assert(agents.nonEmpty)
    assert(agents.forall(_ == customAgent))
  }

  property("default user agent is sent when none is set") {
    val agents = requestUserAgents(CoursierConfiguration())
    assert(agents.nonEmpty)
    assert(agents.forall(_ == CoursierDependencyResolution.defaultUserAgent))
  }

  property("coursierUserAgent names coursier") {
    assert(CoursierDependencyResolution.coursierUserAgent.startsWith("Coursier/2.1 (+https://github.com/coursier"))
  }

  property("defaultUserAgent is coursier's followed by sbt's") {
    val expected = s"${CoursierDependencyResolution.coursierUserAgent} sbt/1 (+https://www.scala-sbt.org/)"
    assert(CoursierDependencyResolution.defaultUserAgent == expected)
    // coursier may add comment tokens of its own, such as "ci" on CI, hence the prefix check
    assert(CoursierDependencyResolution.defaultUserAgent.startsWith("Coursier/2.1 (+https://github.com/coursier"))
  }

  property("sbt.http.agent replaces the whole user agent, even a configured one") {
    val agent = "Custom-Sbt/1.2 (+https://example.org/)"
    val agents = withProperty("sbt.http.agent", agent) {
      requestUserAgents(CoursierConfiguration().withUserAgent(customAgent))
    }
    assert(agents.nonEmpty)
    assert(agents.forall(_ == agent))
  }

  property("sbt.http.agent replaces the default user agent") {
    val agent = "Custom-Sbt/1.2 (+https://example.org/)"
    val agents = withProperty("sbt.http.agent", agent) {
      requestUserAgents(CoursierConfiguration())
    }
    assert(agents.nonEmpty)
    assert(agents.forall(_ == agent))
  }

  property("coursier.http.agent replaces coursier's token in the default user agent") {
    val agent = "Custom-Coursier/1.2 (+https://example.org/)"
    val agents = withProperty(UserAgents.coursierProperty, agent) {
      assert(CoursierDependencyResolution.coursierUserAgent == agent)
      requestUserAgents(CoursierConfiguration())
    }
    assert(agents.nonEmpty)
    assert(agents.forall(_ == s"$agent sbt/1 (+https://www.scala-sbt.org/)"))
  }

  property("the override property names are the plain ones") {
    // what users set, whatever the shading does to string constants in lm-coursier-shaded
    assert(UserAgents.coursierProperty == "coursier.http.agent")
    assert(UserAgents.sbtProperty == "sbt.http.agent")
  }
}
