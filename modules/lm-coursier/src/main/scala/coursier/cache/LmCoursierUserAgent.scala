package coursier.cache

/**
 * Reaches coursier's default User-Agent, which is private to the coursier package.
 *
 * Internal to lm-coursier: this lives in coursier's package only to get at that value.
 * Use lmcoursier.CoursierDependencyResolution.coursierUserAgent and defaultUserAgent instead.
 */
object LmCoursierUserAgent {

  /**
   * Coursier's own User-Agent, overridden by the coursier.http.agent Java property
   * (lmcoursier.internal.shaded.coursier.http.agent in lm-coursier-shaded, because of the shading).
   *
   * Computed on each call, rather than read from CacheUrl.defaultUserAgent, so that the property
   * is taken into account even if it's set after coursier got initialized.
   */
  def coursierUserAgent: String =
    CacheUrl.coursierUserAgent()
}
