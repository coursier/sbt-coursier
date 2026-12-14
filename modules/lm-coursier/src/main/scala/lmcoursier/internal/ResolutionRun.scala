package lmcoursier.internal

import coursier.{CoursierEnv, Resolution, Resolve}
import coursier.cache.CacheEnv
import coursier.cache.internal.ThreadUtil
import coursier.cache.loggers.{FallbackRefreshDisplay, ProgressBarRefreshDisplay, RefreshLogger}
import coursier.core._
import coursier.error.ResolutionError
import coursier.error.ResolutionError.CantDownloadModule
import coursier.ivy.IvyRepository
import coursier.maven.MavenRepositoryLike
import coursier.params.rule.RuleResolution
import coursier.params.Mirror
import coursier.util.{EnvValues, Task}
import sbt.util.Logger

import scala.concurrent.duration.FiniteDuration
import scala.collection.mutable
import java.nio.channels.OverlappingFileLockException

// private[coursier]
object ResolutionRun {

  /**
   * Mirrors from the coursier configuration, plus the ones of Maven's settings.xml
   * only when COURSIER_MAVEN_SETTINGS (or coursier.maven-settings) is set explicitly,
   * since a settings.xml mirror of `*` would otherwise shadow the resolvers of the build.
   * See https://github.com/sbt/sbt/issues/9821
   */
  lazy val defaultMirrors: Seq[Mirror] =
    CoursierEnv.defaultMirrors(
      CoursierEnv.mirrors.read(),
      CoursierEnv.mirrorsExtra.read(),
      CoursierEnv.scalaCliConfig.read(),
      CacheEnv.configDir.read()
    ) ++
      mavenSettingsMirrors(
        CoursierEnv.mavenSettings.read(),
        CoursierEnv.mavenHome.read(),
        CoursierEnv.mavenHomeFallback.read()
      )

  private[lmcoursier] def mavenSettingsMirrors(
    mavenSettings: EnvValues,
    mavenHome: EnvValues,
    mavenHomeFallback: EnvValues
  ): Seq[Mirror] = {
    val explicit = mavenSettings.env.orElse(mavenSettings.prop).exists(_.trim.nonEmpty)
    if (explicit)
      CoursierEnv.defaultMavenSettingsMirrors(mavenSettings, mavenHome, mavenHomeFallback)
    else Nil
  }

  private def resolution(
    params: ResolutionParams,
    verbosityLevel: Int,
    log: Logger,
    configs: Set[Configuration],
    startingResolutionOpt: Option[Resolution]
  ): Either[coursier.error.ResolutionError, Resolution] = {

    val isScalaToolConfig = configs(Configuration("scala-tool"))
    // Ref coursier/coursier#1340 coursier/coursier#1442
    // This treats ScalaTool as a sandbox configuration isolated from other subprojects.
    // Likely this behavior is needed only for ScalaTool configuration where the scala-xml
    // build's ScalaTool configuration transitively loops back to scala-xml's Compile artifacts.
    // In most other cases, it's desirable to allow "x->compile" relationship.
    def isSandboxConfig: Boolean = isScalaToolConfig

    val repositories =
      params.internalRepositories.drop(if (isSandboxConfig) 1 else 0) ++
        params.mainRepositories ++
        params.fallbackDependenciesRepositories

    val rules = params.params.rules ++ params.strictOpt.map(s => Seq((s, RuleResolution.Fail))).getOrElse(Nil)

    val printOptionalMessage = verbosityLevel >= 0 && verbosityLevel <= 1

    def depsRepr(deps: Seq[(Configuration, Dependency)]) =
      deps.map { case (config, dep) =>
        s"${dep.module}:${dep.versionConstraint.asString}:${config.value}->${dep.variantSelector.repr}"
      }.sorted.distinct

    val initialMessage =
      Seq(
        if (verbosityLevel >= 0)
          Seq(s"Updating ${params.projectName}" + (if (params.sbtClassifiers) " (sbt classifiers)" else ""))
        else
          Nil,
        if (verbosityLevel >= 2)
          depsRepr(params.dependencies).map(depRepr =>
            s"  $depRepr"
          )
        else
          Nil
      ).flatten.mkString("\n")

    if (verbosityLevel >= 2) {
      val repoReprs = repositories.map {
        case r: IvyRepository =>
          s"ivy:${r.pattern}"
        case _: InterProjectRepository =>
          "inter-project"
        case r: MavenRepositoryLike =>
          r.root
        case r =>
          // should not happen
          r.toString
      }

      log.info(
        "Repositories:\n" +
          repoReprs.map("  " + _).mkString("\n")
      )
    }

    if (verbosityLevel >= 2)
      log.info(initialMessage)

    val resolveTask: Resolve[Task] = {
      val forceVersions =
        if (isSandboxConfig) Nil
        else
          params.interProjectDependencies.map { p =>
            (p.module, coursier.version.VersionConstraint(p.version0.repr))
          }
      Resolve().copy(
        // re-using various caches from a resolution of a configuration we extend
        initialResolution = startingResolutionOpt,
        dependencies = params.dependencies.collect {
          case (config, dep) if configs(config) =>
            dep
        },
        repositories = repositories,
        mirrors = defaultMirrors,
        resolutionParams = params
          .params
          .addForceVersion0(forceVersions: _*)
          .withForceScalaVersion(params.autoScalaLibOpt.nonEmpty)
          .copy(
            scalaVersionOpt0 = params.autoScalaLibOpt.map { case (_, sv) => coursier.version.VersionConstraint(sv) },
            typelevel = params.params.typelevel,
            rules = rules
          ),
        cache = params
          .cache
          .copy(
            logger = params.loggerOpt.getOrElse {
              RefreshLogger.create(
                if (RefreshLogger.defaultFallbackMode)
                  new FallbackRefreshDisplay()
                else
                  ProgressBarRefreshDisplay.create(
                    if (printOptionalMessage) log.info(initialMessage),
                    if (printOptionalMessage || verbosityLevel >= 2)
                      log.info(s"Resolved ${params.projectName} dependencies")
                  )
              )
            }
          )
      )
    }

    val (period, maxAttempts) = params.retry
    val finalResult: Either[ResolutionError, Resolution] = {

      def retry(attempt: Int, waitOnError: FiniteDuration): Task[Either[ResolutionError, Resolution]] =
        resolveTask
          .io
          .attempt
          .flatMap {
            case Left(e: ResolutionError) =>
              if (isTransientResolutionError(e))
                if (attempt + 1 >= maxAttempts) {
                  log.error(s"Failed, maximum iterations ($maxAttempts) reached")
                  Task.point(Left(e))
                } else {
                  log.warn(s"Attempt ${attempt + 1} failed: $e")
                  Task.completeAfter(retryScheduler, waitOnError).flatMap { _ =>
                    retry(attempt + 1, waitOnError * 2)
                  }
                }
              else
                Task.point(Left(e))
            case Left(e: OverlappingFileLockException) =>
              if (attempt + 1 >= maxAttempts) {
                log.error(s"Failed, maximum iterations ($maxAttempts) reached")
                Task.fail(e)
              } else
                Task.completeAfter(retryScheduler, waitOnError).flatMap { _ =>
                  retry(attempt + 1, waitOnError * 2)
                }
            case Left(ex) =>
              Task.fail(ex)
            case Right(value) =>
              Task.point(Right(value))
          }

      retry(0, period).unsafeRun()(resolveTask.cache.ec)
    }

    finalResult match {
      case Left(err) if params.missingOk => Right(err.resolution)
      case others => others
    }
  }

  def resolutions(
    params: ResolutionParams,
    verbosityLevel: Int,
    log: Logger
  ): Either[coursier.error.ResolutionError, Map[Configuration, Resolution]] = {

    // TODO Warn about possible duplicated modules from source repositories?

    if (verbosityLevel >= 2) {
      log.info("InterProjectRepository")
      for (p <- params.interProjectDependencies)
        log.info(s"  ${p.module}:${p.version0.repr}")
    }

    SbtCoursierCache.default.resolutionOpt(params.resolutionKey).map(Right(_)).getOrElse {
      val resOrError =
        Lock.maybeSynchronized(needsLock = params.loggerOpt.nonEmpty || !RefreshLogger.defaultFallbackMode) {
          val map = new mutable.HashMap[Configuration, Resolution]
          val either = params.orderedConfigs.foldLeft[Either[coursier.error.ResolutionError, Unit]](Right(())) {
            case (acc, (config, extends0)) =>
              for {
                _ <- acc
                initRes = {
                  val it = extends0.iterator.flatMap(map.get(_).iterator)
                  if (it.hasNext) Some(it.next())
                  else None
                }
                allExtends = params.allConfigExtends.getOrElse(config, Set.empty)
                res <- resolution(params, verbosityLevel, log, allExtends, initRes)
              } yield {
                map += config -> res
                ()
              }
          }
          either.map(_ => map.toMap)
        }
      for (res <- resOrError)
        SbtCoursierCache.default.putResolution(params.resolutionKey, res)
      resOrError
    }
  }

  private lazy val retryScheduler = ThreadUtil.fixedScheduledThreadPool(1)

  private[internal] def isTransientResolutionError(e: ResolutionError): Boolean =
    e.errors.exists {
      case err: CantDownloadModule => isTimeout(err) || isServerError(err)
      case _ => false
    }

  private def isTimeout(err: CantDownloadModule): Boolean =
    err.perRepositoryErrors.exists(_.contains("Connection timed out"))

  private def isServerError(err: CantDownloadModule): Boolean =
    err.perRepositoryErrors.exists(_.contains("Server returned HTTP response code: 5"))
}
