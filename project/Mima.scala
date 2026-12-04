import com.typesafe.tools.mima.plugin.MimaPlugin
import com.typesafe.tools.mima.plugin.MimaKeys._
import sbt._
import sbt.Keys._

object Mima {

  /**
   * Versions in the history of HEAD that we check binary compatibility against, from the "v*" git
   * tags (a tag pointing at HEAD itself is left out, so that tag builds compare the release
   * against the former ones)
   */
  val mimaPreviousVersions = settingKey[Seq[String]]("Former versions to check binary compatibility against")

  /**
   * No version before this one is checked: fields added to CoursierConfiguration up to 2.1.7
   * without a `@since` of their own (see the comment of its userAgent field) removed
   * CoursierConfiguration.apply overloads that 2.1.6 and earlier have.
   */
  private def firstCheckedVersion = Seq(2, 1, 7)

  /** Versions that were tagged, but never released on Maven Central, so that MiMA can't fetch them */
  private def notOnCentral = Set("2.1.11", "2.1.15", "2.1.16")

  private val StableVersion = """v(\d+)\.(\d+)\.(\d+)(?:-\d+)?""".r

  private def isCheckedVersion(tag: String): Boolean =
    tag match {
      case StableVersion(major, minor, patch) =>
        val ver = Seq(major.toInt, minor.toInt, patch.toInt)
        val notBefore = ver.zip(firstCheckedVersion).find { case (a, b) => a != b }
          .forall { case (a, b) => a > b }
        notBefore && !notOnCentral(tag.stripPrefix("v"))
      case _ => false
    }

  /**
   * Empty if git fails, so that the build still loads without git or its history (mimaPreviousClassfiles
   * fails in that case below)
   */
  private def previousVersions(repo: File): Seq[String] = {
    val output =
      try sys.process.Process(Seq("git", "tag", "--merged", "HEAD", "--no-contains", "HEAD"), repo).!!
      catch {
        case _: RuntimeException => ""
      }
    output
      .linesIterator
      .map(_.trim)
      .filter(isCheckedVersion)
      .map(_.stripPrefix("v"))
      .toVector
      .sortBy(_.split("[.-]").map(_.toInt).toSeq)(Ordering.Implicits.seqDerivedOrdering)
  }

  def settings: Seq[Setting[_]] = Seq(
    mimaPreviousVersions := previousVersions((ThisBuild / baseDirectory).value),
    MimaPlugin.autoImport.mimaPreviousArtifacts := {
      mimaPreviousVersions.value.toSet.map { (ver: String) =>
        (organization.value % moduleName.value % ver).cross(crossVersion.value)
      }
    },
    // Fail rather than check nothing, if the git tags aren't there (shallow clone…)
    mimaPreviousClassfiles := {
      val previous = mimaPreviousClassfiles.value
      if (mimaPreviousVersions.value.isEmpty)
        sys.error(
          "No former version to check binary compatibility against found in the git tags. " +
            "Fetch them, with 'git fetch --tags', or 'fetch-depth: 0' for actions/checkout on GitHub Actions."
        )
      previous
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
