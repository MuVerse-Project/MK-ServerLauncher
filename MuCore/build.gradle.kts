plugins{
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

group = "me.mucloud"
version = "VoidLand_V0_Beta"

dependencies {
    implementation(kotlin("reflect"))

    implementation(libs.bundles.gson.pack)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.netty.all)
    implementation(libs.okHttp)
    implementation(libs.nightconfig)
    implementation(libs.slf4jAPI)

    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}