// SQL access to PostgreSQL, MySQL, MariaDB, H2, SQL Server, and Oracle through R2DBC. Add the driver for the database you use.
plugins {
    id("vaxcer.kotlin-library")
    id("vaxcer.configuration-metadata")
    id("vaxcer.publish")
}

ksp {
    arg("vaxcer.bind.org.vaxcer.data.DatabaseProperties", "vaxcer.data.datasource")
}

description = "SQL access to PostgreSQL, MySQL, MariaDB, H2, SQL Server, and Oracle through R2DBC"

kotlin.sourceSets.main { kotlin.srcDir("src/shared/kotlin") }

dependencies {
    api(project(":vaxcer-core"))
    api(libs.r2dbc.spi)
    api(libs.coroutines.core)
    implementation(libs.r2dbc.pool)
    implementation(libs.coroutines.reactive)
    implementation(libs.coroutines.reactor)
    implementation(libs.slf4j.api)

    // The typed JSON column helpers use Jackson only when an application calls them.
    compileOnly(platform(libs.jackson.bom))
    compileOnly(libs.jackson.databind)
    compileOnly(libs.jackson.module.kotlin)

    testImplementation(platform(libs.jackson.bom))
    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.module.kotlin)
    testImplementation(libs.mockk)
}
