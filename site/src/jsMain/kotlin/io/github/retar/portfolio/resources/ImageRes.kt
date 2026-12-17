package io.github.retar.portfolio.resources

enum class ImageRes(
    val path: String,
    val intrinsicWidth: Int? = null,
    val intrinsicHeight: Int? = null,
) {

    ParrotWebLibrary("/parrot/parrot-web-library.webp", 1056, 640),
    KokoroThreadsArticle("/articles/kokoro_threads_android.webp", 640, 353),
    DroidSimArticle("/articles/droidsim_android_app_on_mac.webp", 640, 353),
    CorsBridgeArticle("/articles/browser_extension_cors_bridge.webp", 640, 353),
    ScreenReaderArticle("/articles/compose_web_screen_reader.webp", 640, 353),
    ColdStartArticle("/articles/cold_start_baseline_profile.webp", 640, 353),
    WebVoicesArticle("/articles/neural_voices_browser.webp", 640, 353),
    PasswordManagersArticle("/articles/password_managers_web.webp", 640, 353),
    TtsSharedKotlinArticle("/articles/tts_shared_kotlin.webp", 640, 353),
    WebWasmArticle("/articles/kotlin_wasm_browser.webp", 640, 353),
    ReadAlongArticle("/articles/epub_read_along.webp", 640, 353),
    PositionSyncArticle("/articles/syncing_positions.webp", 640, 353),
    OpdsArticle("/articles/opds_catalogue.webp", 640, 353),
    OnDeviceTtsArticle("/articles/on_device_tts.webp", 640, 353),
    AppsFlyerArticle("/articles/appsflyer_kmp.webp", 640, 353),
    InfiniteCarouselArticle("/articles/infinite_carousel.webp", 640, 353),
    SQLCipherArticle("/articles/sqlcipher_kotlin_native.webp", 640, 349),

    ParrotIcon("/parrot/parrot-icon.webp", 112, 112),
    ParrotScreenshot1("/parrot/parrot-screenshot-1.webp", 600, 1300),
    ParrotScreenshot2("/parrot/parrot-screenshot-2.webp", 600, 1300),
    ParrotScreenshot3("/parrot/parrot-screenshot-3.webp", 600, 1300),
    ParrotScreenshot4("/parrot/parrot-screenshot-4.webp", 600, 1300),
    ParrotScreenshot5("/parrot/parrot-screenshot-5.webp", 600, 1300),

    ProfileImage("/profile/profile_image.webp", 299, 374),
}
