package com.bulut.cloudbot.update

const val CLOUD_SIGNER = "0a5d5f521c32dc7b991b37d3d2cd111e8454c71a4bcb4ff65977f81370c905e6"
const val CLOUD_PACKAGE = "com.bulut.cloudbot"
data class ReleaseAsset(val id: Long,val name: String,val size: Long,val digest: String?)
data class UpdateDelta(val fromBuild: Long,val baseSha: String,val baseSize: Long,val asset: ReleaseAsset,val sha: String)
enum class DeltaUnavailable(val explanation: String) {
    NO_BASE("Kurulu APK tek parça olarak okunamıyor."),
    NO_PATCH("Kurulu sürüm için bu yayında doğrudan delta yok."),
    ASSET_MISMATCH("Delta dosyası veya özeti yayın bilgisiyle eşleşmiyor."),
    BASE_SIZE("Kurulu APK boyutu orijinal yayınla eşleşmiyor."),
    BASE_HASH("Kurulu APK SHA-256 özeti orijinal yayınla eşleşmiyor.")
}
internal fun deltaBaseIssue(actualSize: Long,expectedSize: Long,actualHash: () -> String,expectedHash: String): DeltaUnavailable? =
    if (actualSize != expectedSize) DeltaUnavailable.BASE_SIZE
    else if (actualHash() != expectedHash) DeltaUnavailable.BASE_HASH else null
data class UpdateOffer(val build: Long,val apk: ReleaseAsset,val apkSha: String,val delta: UpdateDelta?,
                       val deltaUnavailable: DeltaUnavailable? = null)
enum class UpdatePhase { IDLE, CHECKING, OFFER, PAUSED, DOWNLOADING, PATCHING, VERIFYING, READY, INSTALLING, CONFIRM, FAILURE, CURRENT }
data class UpdateState(val phase: UpdatePhase = UpdatePhase.IDLE,val message: String = "Güncellemeleri kontrol et.",
                       val offer: UpdateOffer? = null,val done: Long = 0,val total: Long = 0,val bytesPerSecond:Long=0)

