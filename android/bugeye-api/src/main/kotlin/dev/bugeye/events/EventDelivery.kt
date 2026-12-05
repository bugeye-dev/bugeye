package dev.bugeye.events

/**
 * What one analytics destination received for an event.
 *
 * @property sentName The name sent, when it differs from the event's own.
 * @property sentProperties The complete property set sent, when it differs from the event's.
 * @property droppedKeys Event property keys that are absent from [sentProperties].
 */
public class EventDelivery @JvmOverloads constructor(
    public val destination: String,
    public val status: Status = Status.SENT,
    public val sentName: String? = null,
    public val sentProperties: Map<String, Any?>? = null,
    public val droppedKeys: List<String> = emptyList(),
    public val notes: List<String> = emptyList(),
) {

    /** Whether the destination got the event as logged. */
    public enum class Status { SENT, SENT_WITH_CHANGES, NOT_SENT }

    override fun equals(other: Any?): Boolean =
        other is EventDelivery && destination == other.destination && status == other.status &&
            sentName == other.sentName && sentProperties == other.sentProperties &&
            droppedKeys == other.droppedKeys && notes == other.notes

    override fun hashCode(): Int =
        listOf(destination, status, sentName, sentProperties, droppedKeys, notes).hashCode()

    override fun toString(): String =
        "EventDelivery(destination=$destination, status=$status, sentName=$sentName, " +
            "sentProperties=$sentProperties, droppedKeys=$droppedKeys, notes=$notes)"
}
