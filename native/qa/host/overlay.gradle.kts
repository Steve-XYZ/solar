
android.testOptions.unitTests.isIncludeAndroidResources = true
dependencies {
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
}
tasks.withType<Test>().configureEach {
    maxHeapSize = "1900m"
    jvmArgs("-XX:ActiveProcessorCount=3", "-Djava.awt.headless=true")
    systemProperty("robolectric.dependency.dir", rootProject.file("robot-cache").absolutePath)
    systemProperty("qa.folder", rootProject.file("screens").absolutePath)
    testLogging {
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
