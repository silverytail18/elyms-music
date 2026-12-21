package my.elyms.music.data.protocol

// Validate before publishing a snapshot or accepting a candidate's first page.
internal fun Tracks.validPage(offset: Int): Boolean {
    val end = offset.toLong() + songlist.size
    return songlist_size == songlist.size && end <= total_song_num &&
        (songlist.isNotEmpty() || total_song_num == 0) &&
        hasmore == (if (end < total_song_num) 1 else 0)
}
