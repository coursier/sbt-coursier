package lmcoursier

import lmcoursier.syntax._
import org.scalatest.propspec.AnyPropSpec
import sbt.librarymanagement.ModuleID

import scala.util.Try

/** User-Agent of the requests fetching protocol handlers, before the resolution itself */
class ProtocolHandlerUserAgentSpec extends AnyPropSpec {

  import UserAgentSpec._

  private val customAgent = s"${CoursierDependencyResolution.coursierUserAgent} sbt/1.99 (+https://www.scala-sbt.org/)"

  private def protocolHandlerRequests(
    conf: CoursierConfiguration,
    protocolHandlerConf: CoursierConfiguration
  ): Seq[Request] =
    withServer(notFound) { baseUrl =>
      val depRes = CoursierDependencyResolution(
        configuration(conf, baseUrl),
        Some(
          configuration(protocolHandlerConf, baseUrl)
            .withProtocolHandlerDependencies(Vector(ModuleID("org.example", "handler", "1.0")))
        )
      )
      // fetching the protocol handler fails (everything is a 404), which throws
      Try(update(depRes))
    }._2.filter(_.path.contains("/handler/"))

  property("protocol handler configuration inherits the user agent") {
    val requests = protocolHandlerRequests(CoursierConfiguration().withUserAgent(customAgent), CoursierConfiguration())
    assert(requests.nonEmpty)
    assert(requests.forall(_.userAgent == customAgent))
  }

  property("protocol handler configuration can have a user agent of its own") {
    val agent = "Other/1.0 (+https://example.org/)"
    val requests = protocolHandlerRequests(
      CoursierConfiguration().withUserAgent(customAgent),
      CoursierConfiguration().withUserAgent(agent)
    )
    assert(requests.nonEmpty)
    assert(requests.forall(_.userAgent == agent))
  }

  property("protocol handler configuration sends the default user agent if none is set") {
    val requests = protocolHandlerRequests(CoursierConfiguration(), CoursierConfiguration())
    assert(requests.nonEmpty)
    assert(requests.forall(_.userAgent == CoursierDependencyResolution.defaultUserAgent))
  }
}
