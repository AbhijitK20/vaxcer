group = "io.github.vaxcer"
// The release workflow sets -PreleaseVersion when it builds a tag.
version = providers.gradleProperty("releaseVersion").get()
