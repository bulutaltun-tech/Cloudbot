package com.bulut.cloudbot.vision

/** Whitelisted OCR semantics only. Never store or log arbitrary text. */
internal object ActionText {
    private val tokens=mapOf(
        "roadside shop" to "context:shop","yol kenarı dükkanı" to "context:shop",
        "truck orders" to "context:truck","kamyon siparişleri" to "context:truck",
        "boat orders" to "context:boat","gemi siparişleri" to "context:boat",
        "animal feeding" to "context:animal","hayvan besleme" to "context:animal",
        "production" to "context:production","üretim" to "context:production",
        "collect animal product" to "act:animal_collect","hayvan ürünü topla" to "act:animal_collect",
        "feed animal" to "act:feed","hayvanı besle" to "act:feed",
        "collect product" to "act:machine_collect","ürünü topla" to "act:machine_collect",
        "start production" to "act:produce","üretimi başlat" to "act:produce",
        "send truck" to "act:truck","kamyonu gönder" to "act:truck",
        "fill crate" to "act:boat_crate","kasayı doldur" to "act:boat_crate",
        "send boat" to "act:boat_send","gemiyi gönder" to "act:boat_send",
        "animal fed" to "done:feed","hayvan beslendi" to "done:feed",
        "animal product collected" to "done:animal_collect","hayvan ürünü toplandı" to "done:animal_collect",
        "product collected" to "done:machine_collect","ürün toplandı" to "done:machine_collect",
        "production started" to "done:produce","üretim başladı" to "done:produce",
        "truck sent" to "done:truck","kamyon gönderildi" to "done:truck",
        "crate filled" to "done:boat_crate","kasa dolduruldu" to "done:boat_crate",
        "order ready" to "ready:truck","sipariş hazır" to "ready:truck",
        "crate ready" to "ready:boat_crate","kasa hazır" to "ready:boat_crate",
        "boat ready" to "ready:boat_send","gemi hazır" to "ready:boat_send",
        "boat sent" to "done:boat_send","gemi gönderildi" to "done:boat_send")
        .mapKeys { normalizeSceneLabel(it.key) }
    private val price=Regex("buy ([1-9][0-9]?) for ([1-9][0-9]{0,5}) coins?")
    private val trPrice=Regex("([1-9][0-9]?) adet ([1-9][0-9]{0,5}) altina satin al")
    private val balance=Regex("(?:coins|altin)[: ]+([0-9]{1,9})")
    private val required=Regex("(?:required|gerekli)[: ]+([1-9][0-9]{0,5})")
    private val stock=Regex("(?:stock|stok)[: ]+([0-9]{1,6})")
    private val danger=Regex("(?:^|[^a-z0-9])(?:diamonds?|gems?|elmas|premium|real money|gerçek para|payment|ödeme|google play|in app purchase)(?:$|[^a-z0-9])")
    fun resolve(text:String):SceneLabel? {
        if(text.length !in 2..100)return null
        val n=normalizeSceneLabel(text)
        val id=if(n.any { it in listOf('₺','$','€','£') } || danger.containsMatchIn(n)) "blocked" else tokens[n] ?: (price.matchEntire(n) ?: trPrice.matchEntire(n))?.let { "offer:${it.groupValues[1]}:${it.groupValues[2]}" }
            ?: balance.matchEntire(n)?.let { "coins:${it.groupValues[1]}" }
            ?: stock.matchEntire(n)?.let { "stock:${it.groupValues[1]}" }
            ?: required.matchEntire(n)?.let { "required:${it.groupValues[1]}" }
            ?: (if(Regex("(?i)\\b(buy|purchase|satın al|satin al|harca|spend|pay)\\b").containsMatchIn(n)) "blocked" else null)
            ?: return null
        return SceneLabel(ObjectKind.DETECTED_UNKNOWN,"ui:"+id,id)
    }
}
