package dev.bugeye.links

/** One entry in the link launcher. [url] is opened as an `ACTION_VIEW` intent. */
public class DevLink(
    public val title: String,
    public val url: String,
) {

    override fun equals(other: Any?): Boolean = other is DevLink && title == other.title && url == other.url

    override fun hashCode(): Int = 31 * title.hashCode() + url.hashCode()

    override fun toString(): String = "DevLink(title=$title, url=$url)"
}
