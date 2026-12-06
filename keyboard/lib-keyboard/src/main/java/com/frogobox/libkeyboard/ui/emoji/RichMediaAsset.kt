package com.frogobox.libkeyboard.ui.emoji

enum class RichMediaKind {
    GIF,
    STICKER
}

data class RichMediaAsset(
    val id: String,
    val label: String,
    val assetPath: String,
    val fileName: String,
    val mimeType: String,
    val kind: RichMediaKind
)

object BundledRichMediaCatalog {
    val gifs: List<RichMediaAsset> = listOf(
        RichMediaAsset("gif_heart", "Heart", "media/gifs/gif_heart.gif", "gif_heart.gif", "image/gif", RichMediaKind.GIF),
        RichMediaAsset("gif_sparkle", "Sparkle", "media/gifs/gif_sparkle.gif", "gif_sparkle.gif", "image/gif", RichMediaKind.GIF),
        RichMediaAsset("gif_wave", "Wave", "media/gifs/gif_wave.gif", "gif_wave.gif", "image/gif", RichMediaKind.GIF),
        RichMediaAsset("gif_smile", "Smile", "media/gifs/gif_smile.gif", "gif_smile.gif", "image/gif", RichMediaKind.GIF),
        RichMediaAsset("gif_rocket", "Rocket", "media/gifs/gif_rocket.gif", "gif_rocket.gif", "image/gif", RichMediaKind.GIF),
        RichMediaAsset("gif_check", "Done", "media/gifs/gif_check.gif", "gif_check.gif", "image/gif", RichMediaKind.GIF)
    )

    val stickers: List<RichMediaAsset> = listOf(
        RichMediaAsset("sticker_love", "Love", "media/stickers/sticker_love.png", "sticker_love.png", "image/png", RichMediaKind.STICKER),
        RichMediaAsset("sticker_sparkle", "Sparkle", "media/stickers/sticker_sparkle.png", "sticker_sparkle.png", "image/png", RichMediaKind.STICKER),
        RichMediaAsset("sticker_happy", "Happy", "media/stickers/sticker_happy.png", "sticker_happy.png", "image/png", RichMediaKind.STICKER),
        RichMediaAsset("sticker_ok", "OK", "media/stickers/sticker_ok.png", "sticker_ok.png", "image/png", RichMediaKind.STICKER),
        RichMediaAsset("sticker_launch", "Launch", "media/stickers/sticker_launch.png", "sticker_launch.png", "image/png", RichMediaKind.STICKER),
        RichMediaAsset("sticker_hello", "Hello", "media/stickers/sticker_hello.png", "sticker_hello.png", "image/png", RichMediaKind.STICKER)
    )
}
