package lmcoursier.internal

/**
 * Computes the User-Agent lm-coursier sends with its HTTP requests.
 *
 * Use lmcoursier.CoursierDependencyResolution.coursierUserAgent and defaultUserAgent from outside lm-coursier.
 */
// private[lmcoursier]
object UserAgents {

  // Built at runtime rather than written as a single literal: when building lm-coursier-shaded, the
  // shading rewrites string constants starting with "coursier." into "lmcoursier.internal.shaded.coursier.…",
  // which would make us read the relocated property name, rather than the one users actually set.
  val coursierProperty: String = Seq("coursier", "http", "agent").mkString(".")
  val sbtProperty: String = "sbt.http.agent"

  private def prop(name: String): Option[String] =
    sys.props.get(name).filter(_.trim.nonEmpty)

  /**
   * Coursier's own product token. The coursier.http.agent Java property replaces it, then
   * lmcoursier.internal.shaded.coursier.http.agent, the name coursier itself reads in lm-coursier-shaded.
   */
  def coursierUserAgent: String =
    prop(coursierProperty).getOrElse(coursier.cache.LmCoursierUserAgent.coursierUserAgent)

  def defaultUserAgent: String =
    s"$coursierUserAgent sbt/1 (+https://www.scala-sbt.org/)"

  /**
   * The User-Agent to send, given the one configured, if any: the sbt.http.agent Java property
   * if it's set, else the configured one, else the default.
   */
  def userAgent(configured: Option[String]): String =
    prop(sbtProperty).orElse(configured).getOrElse(defaultUserAgent)
}
