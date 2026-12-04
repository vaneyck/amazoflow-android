plugins {
    id("com.android.library") version "8.11.1" apply false
    id("com.android.application") version "8.11.1" apply false
}

allprojects {
    group = "com.amazoflow"
    version = providers.gradleProperty("VERSION_NAME").getOrElse("0.1.0-SNAPSHOT")
}

// Publishing target: GitHub Packages. Credentials come from GITHUB_ACTOR/GITHUB_TOKEN (CI) or
// gpr.user/gpr.token Gradle properties (a dev machine; token needs write:packages).
subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/vaneyck/amazoflow-android")
                    credentials {
                        username = System.getenv("GITHUB_ACTOR") ?: providers.gradleProperty("gpr.user").orNull
                        password = System.getenv("GITHUB_TOKEN") ?: providers.gradleProperty("gpr.token").orNull
                    }
                }
            }
        }
    }
}
