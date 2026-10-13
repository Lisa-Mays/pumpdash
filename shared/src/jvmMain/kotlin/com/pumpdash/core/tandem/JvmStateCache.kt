package com.pumpdash.core.tandem

/**
 * No Tandem state cache on the JVM. The JVM target is desktop tooling and the
 * test harness; neither benefits from the cache, and returning null keeps the
 * test suite free of on-disk side effects.
 */
actual fun platformTandemStateCache(group: String?): StateCache? = null
