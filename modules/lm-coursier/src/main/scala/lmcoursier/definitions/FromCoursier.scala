package lmcoursier.definitions

// TODO Make private[lmcoursier]
// private[coursier]
object FromCoursier {

  def cachePolicy(r: coursier.cache.CachePolicy): CachePolicy =
    r match {
      case coursier.cache.CachePolicy.LocalOnly => CachePolicy.LocalOnly
      case coursier.cache.CachePolicy.LocalOnlyIfValid => CachePolicy.LocalOnlyIfValid
      case coursier.cache.CachePolicy.LocalUpdateChanging => CachePolicy.LocalUpdateChanging
      case coursier.cache.CachePolicy.LocalUpdate => CachePolicy.LocalUpdate
      case coursier.cache.CachePolicy.UpdateChanging => CachePolicy.UpdateChanging
      case coursier.cache.CachePolicy.Update => CachePolicy.Update
      case coursier.cache.CachePolicy.FetchMissing => CachePolicy.FetchMissing
      case coursier.cache.CachePolicy.ForceDownload => CachePolicy.ForceDownload
      // The variants of the policies above that reject changing artifacts have no counterpart
      // in lmcoursier.definitions.CachePolicy, so we map them to the policies they derive from.
      case coursier.cache.CachePolicy.NoChanging.LocalOnly => CachePolicy.LocalOnly
      case coursier.cache.CachePolicy.NoChanging.LocalUpdate => CachePolicy.LocalUpdate
      case coursier.cache.CachePolicy.NoChanging.FetchMissing => CachePolicy.FetchMissing
      case coursier.cache.CachePolicy.NoChanging.ForceDownload => CachePolicy.ForceDownload
    }
}
