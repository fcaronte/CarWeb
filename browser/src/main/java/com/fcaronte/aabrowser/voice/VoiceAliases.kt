package com.fcaronte.aabrowser.voice

/** Other spellings of the site names that appear in the phrases (voice recognition in the various languages). */
internal object VoiceAliases {
    // Altre grafie dei nomi che compaiono negli schemi (riconoscimento vocale nelle varie lingue). Solo parole
    // intere ("загугли" non diventa "заgoogleи"), tranne il cinese che non separa le parole
    const val NO_LETTER_BEFORE = "(?<![\\p{L}\\p{N}\\p{M}])"
    const val NO_LETTER_AFTER = "(?![\\p{L}\\p{N}\\p{M}])"

    fun word(pattern: String) = Regex("$NO_LETTER_BEFORE(?:$pattern)$NO_LETTER_AFTER")

    val ALL: List<Pair<Regex, String>> = listOf(
        word("you\\s*tube") to "youtube",
        word("yt\\s+music") to "youtube music",
        word("ютьюб[еау]?|ютуб[еау]?") to "youtube",
        word("(?:ال)?يوتيوب") to "youtube",
        word("यू\\s*ट्यूब|यूटयूब") to "youtube",
        Regex("油管") to "youtube",
        Regex("youtube\\s*(?:(?:музыка|музыке|мьюзик|ميوزك|ميوزيك|म्यूजिक)$NO_LETTER_AFTER|音乐)") to "youtube music",
        word("car\\s+web") to "carweb",
        word("a\\s*a\\s*b\\s+media") to "carweb media",
        word("i\\s*p\\s*t\\s*v") to "iptv",
        word("t\\s+v|tiv[uù]") to "tv",
        word("гугл[еау]?") to "google",
        word("جوجل|غوغل|قوقل") to "google",
        word("गूगल") to "google",
        Regex("谷歌") to "google",
        word("амазон[еау]?") to "amazon",
        word("википеди[яиюе]") to "wikipedia",
        word("нетфликс[еау]?") to "netflix",
        word("спотифа[йе]") to "spotify",
        word("امازون") to "amazon",
        word("ويكيبيديا") to "wikipedia",
        word("نتفليكس") to "netflix",
        word("سبوتيفاي") to "spotify",
        word("अमेजन") to "amazon",
        word("विकिपीडिया") to "wikipedia",
        word("नेटफ्लिक्स") to "netflix",
        word("स्पॉटिफाई") to "spotify",
        Regex("亚马逊") to "amazon",
        Regex("维基百科") to "wikipedia",
        Regex("网飞") to "netflix"
    )
}
