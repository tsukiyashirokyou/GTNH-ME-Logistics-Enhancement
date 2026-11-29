
plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

// Keep release metadata and artifact names independent of Git tags and working-tree state.
version = providers.gradleProperty("modVersion").get()
extra["modVersion"] = version.toString()
