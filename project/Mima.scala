import com.typesafe.tools.mima.plugin.MimaPlugin
import com.typesafe.tools.mima.plugin.MimaKeys._
import sbt._
import sbt.Keys._

object Mima {

  /** Versions of lm-coursier-shaded we check binary compatibility against.
    *
    * Only versions that are on Maven Central can be listed here: 2.1.11, 2.1.15 and 2.1.16 were
    * tagged, but never released there. Add new versions once they are published.
    *
    * Versions before 2.1.7 aren't checked: fields added to CoursierConfiguration up to 2.1.7
    * without a `@since` of their own (see the comment of its userAgent field) removed
    * CoursierConfiguration.apply overloads that 2.1.6 and earlier have.
    */
  def binaryCompatibilityVersions: Set[String] = Set(
    "2.1.7",
    "2.1.8",
    "2.1.9",
    "2.1.10",
    "2.1.12",
    "2.1.13",
    "2.1.14"
  )

  def settings: Seq[Setting[_]] = Seq(
    MimaPlugin.autoImport.mimaPreviousArtifacts := {
      binaryCompatibilityVersions.map { ver =>
        (organization.value % moduleName.value % ver).cross(crossVersion.value)
      }
    }
  )

  lazy val lmCoursierFilters = {
    mimaBinaryIssueFilters ++= {
      import com.typesafe.tools.mima.core._

      Seq(
        // spurious errors on CI
        ProblemFilters.exclude[IncompatibleSignatureProblem]("*"),
        // Methods that shouldn't have been there
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.FileCredentials.get"),
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.DirectCredentials.matches"),
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.DirectCredentials.get"),
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.DirectCredentials.autoMatches"),
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.Credentials.get"),
        // Removed unused method, shouldn't have been there in the first place
        ProblemFilters.exclude[DirectMissingMethodProblem]("lmcoursier.credentials.DirectCredentials.authentication"),
        // ignore shaded and internal stuff related errors
        (pb: Problem) => pb.matchName.forall(!_.startsWith("lmcoursier.internal."))
      )
    }
  }

  lazy val lmCoursierShadedFilters = {
    mimaBinaryIssueFilters ++= {
      import com.typesafe.tools.mima.core._

      Seq(
        // spurious errors on CI
        ProblemFilters.exclude[IncompatibleSignatureProblem]("*"),
        // Should have been put under lmcoursier.internal?
        (pb: Problem) => pb.matchName.forall(!_.startsWith("lmcoursier.definitions.ToCoursier.")),
        (pb: Problem) => pb.matchName.forall(!_.startsWith("lmcoursier.definitions.FromCoursier."))
      )
    }
  }

}
