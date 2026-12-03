package cl.jxr.aeriolite

/** What to send to the TV. */
data class CastMedia(
    val url: String,
    val title: String,
    val subtitle: String,
    val image: String,
    val live: Boolean,
    val ext: String,
    val positionMs: Long,
    /** Live: the channel's other options, tried in order when the TV can't play this one (MPEG-2). */
    val alts: List<String> = emptyList(),
    /** Live: called with the option actually sent to the TV, when it had to change. */
    val onOption: ((String) -> Unit)? = null,
)

/** A Chromecast / Google TV found on the network ([handle] belongs to the Cast library). */
class CastRoute(val name: String, val handle: Any)
