package com.mayureshraval.accessnav.nav

/** Connectivity changes must never overwrite the rider's preferred online provider. */
internal object MapAvailability {
    fun automatic(validated: Boolean, enabled: Boolean, forced: Boolean, available: () -> Boolean) =
        enabled && !forced && !validated && available()

    fun showMap(mapEnabled: Boolean, explicitHud: Boolean, automatic: Boolean,
                coverage: Boolean, needsGoogleKey: Boolean) =
        coverage || (automatic && !explicitHud) || (mapEnabled && !needsGoogleKey)
}
