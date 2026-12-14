package lmcoursier.internal

import coursier.cache.loggers.RefreshLogger
import coursier.core.Resolution.ModuleVersionConstraint
import coursier.core._
import coursier.util.Print
import sbt.librarymanagement.UpdateReport
import sbt.util.Logger

// private[coursier]
object UpdateRun {

  // Move back to coursier.util (in core module) after 1.0?
  private def allDependenciesByConfig(
    res: Map[Configuration, Resolution],
    depsByConfig: Map[Configuration, Seq[Dependency]],
    configs: Map[Configuration, Set[Configuration]]
  ): Map[Configuration, Set[Dependency]] = {

    val allDepsByConfig = depsByConfig.map {
      case (config, deps) =>
        config -> res(config).subset0(deps).toTry.get.minDependencies
    }

    val filteredAllDepsByConfig = allDepsByConfig.map {
      case (config, allDeps) =>
        val allExtendedConfigs = configs.getOrElse(config, Set.empty) - config
        val inherited = allExtendedConfigs
          .flatMap(allDepsByConfig.getOrElse(_, Set.empty))

        config -> (allDeps -- inherited)
    }

    filteredAllDepsByConfig
  }

  // Move back to coursier.util (in core module) after 1.0?
  private def dependenciesWithConfig(
    res: Map[Configuration, Resolution],
    depsByConfig: Map[Configuration, Seq[Dependency]],
    configs: Map[Configuration, Set[Configuration]]
  ): Set[Dependency] =
    allDependenciesByConfig(res, depsByConfig, configs)
      .flatMap {
        case (config, deps) =>
          deps.map(dep => withConfiguration(dep, config --> configuration(dep)))
      }
      .groupBy(withConfiguration(_, Configuration.empty))
      .map {
        case (dep, l) =>
          withConfiguration(dep, Configuration.join(l.map(configuration).toSeq: _*))
      }
      .toSet

  private def configuration(dep: Dependency): Configuration =
    dep.variantSelector.asConfiguration.getOrElse {
      sys.error(s"Unexpected attribute-based variant selector for ${dep.module}")
    }

  private def withConfiguration(dep: Dependency, config: Configuration): Dependency =
    dep.copy(variantSelector = VariantSelector.ConfigurationBased(config))

  def update(
    params: UpdateParams,
    verbosityLevel: Int,
    log: Logger
  ): UpdateReport = Lock.maybeSynchronized(needsLock = !RefreshLogger.defaultFallbackMode) {
    val depsByConfig = grouped(params.dependencies)

    if (verbosityLevel >= 2) {
      val finalDeps = dependenciesWithConfig(
        params.res,
        depsByConfig,
        params.configs
      )

      val projCache =
        params.res.values.foldLeft(Map.empty[ModuleVersionConstraint, Project])(_ ++ _.projectCache0.mapValues(_._2))
      val repr = Print.dependenciesUnknownConfigs0(finalDeps.toVector, projCache)
      log.info(repr.split('\n').map("  " + _).mkString("\n"))
    }

    SbtUpdateReport(
      params.thisModule,
      depsByConfig,
      params.res.toVector.sortBy(_._1.value), // FIXME Order by config topologically?
      params.interProjectDependencies.toVector,
      params.classifiers,
      params.artifactFileOpt,
      params.fullArtifacts,
      log,
      includeSignatures = params.includeSignatures,
      classpathOrder = params.classpathOrder,
      missingOk = params.missingOk,
      params.forceVersions,
      params.classLoaders,
    )
  }

  private def grouped[K, V](map: Seq[(K, V)]): Map[K, Seq[V]] =
    map
      .groupBy(_._1)
      .mapValues(_.map(_._2))
      .iterator
      .toMap

}
