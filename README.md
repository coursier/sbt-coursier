# sbt-coursier


[![Build status](https://github.com/coursier/sbt-coursier/workflows/CI/badge.svg)](https://github.com/coursier/sbt-coursier/actions?query=workflow%3ACI)
[![Maven Central](https://img.shields.io/maven-central/v/io.get-coursier/lm-coursier-shaded_2.12.svg)](https://maven-badges.herokuapp.com/maven-central/io.get-coursier/lm-coursier-shaded_2.12)

[coursier](https://github.com/coursier/coursier)-based `DependencyResolution` implementation
for sbt's library management, published as `lm-coursier-shaded`

See the [coursier documentation](https://github.com/coursier/coursier)
for more details.

## User-Agent

lm-coursier sends a User-Agent with all its HTTP requests, as repositories like Maven Central
[rate-limit](https://central.sonatype.org/faq/429-error/) requests that don't say which tool sends them.
By default, it is coursier's own followed by an sbt one, like
```text
Coursier/2.1 (+https://github.com/coursier) sbt/1 (+https://www.scala-sbt.org/)
```

Tools embedding lm-coursier, like sbt, should set their own, with major.minor versions only:
```scala
import lmcoursier.{CoursierConfiguration, CoursierDependencyResolution}
import lmcoursier.syntax._

CoursierConfiguration()
  .withUserAgent(s"${CoursierDependencyResolution.coursierUserAgent} sbt/1.13 (+https://www.scala-sbt.org/)")
```

Users can override it with Java properties:
- `sbt.http.agent` replaces the whole User-Agent, configured or not,
- `coursier.http.agent` replaces coursier's part (`CoursierDependencyResolution.coursierUserAgent`).
  `lmcoursier.internal.shaded.coursier.http.agent`, the name the shading gives to that property in
  `lm-coursier-shaded`, is still read too, with a lower precedence.
