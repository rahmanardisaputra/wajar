plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.woka.waserver"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.woka.waserver"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.2.2"

        buildConfigField("String", "PORTAL_SUBDOMAIN_URL", "\"https://portal.wokaproject.id\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Wajib true agar libnode.so, libcloudflared.so, dan shared library
            // diekstrak ke applicationInfo.nativeLibraryDir (lolos W^X Android 10+)
            useLegacyPackaging = true
        }
    }
}

// Otomatis pastikan node_modules tersedia & buat manifest file untuk ekstraksi aset cepat
val prepareNodejsAssets by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets/nodejs-server").asFile
    doLast {
        if (!assetsDir.exists()) {
            throw GradleException("Folder assets/nodejs-server tidak ditemukan: $assetsDir")
        }
        val nodeModulesDir = File(assetsDir, "node_modules")
        if (!nodeModulesDir.exists()) {
            logger.lifecycle("Menjalankan npm install --omit=dev di $assetsDir ...")
            val proc = ProcessBuilder("npm", "install", "--omit=dev", "--no-audit", "--no-fund")
                .directory(assetsDir)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("npm install gagal (exit=$code):\n$out")
            }
        }
        // Hapus .bin symlinks agar aapt2 tidak gagal dan ekstraksi lebih bersih
        val binDir = File(nodeModulesDir, ".bin")
        if (binDir.exists()) {
            binDir.deleteRecursively()
        }
        // Buat manifest daftar file sesuai aturan inklusi aapt2 (abaikan dotfile/dotdir & file backup)
        val manifestFile = File(assetsDir, "asset-manifest.txt")
        val ignoredExact = setOf("thumbs.db", "picasa.ini", "cvs")
        val files = assetsDir.walkTopDown()
            .onEnter { dir ->
                dir == assetsDir || (!dir.name.startsWith(".") && dir.name.lowercase() !in ignoredExact)
            }
            .filter { f ->
                f.isFile &&
                    f.name != "asset-manifest.txt" &&
                    !f.name.startsWith(".") &&
                    !f.name.endsWith("~") &&
                    !f.name.endsWith(".scc") &&
                    f.name.lowercase() !in ignoredExact
            }
            .map { it.relativeTo(assetsDir).path.replace(File.separatorChar, '/') }
            .sorted()
            .toList()
        manifestFile.writeText(files.joinToString("\n"))
        logger.lifecycle("Manifest aset Node.js dibuat: ${files.size} file")
    }
}

tasks.named("preBuild") {
    dependsOn(prepareNodejsAssets)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
