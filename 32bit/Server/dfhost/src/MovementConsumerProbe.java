/** Test fixture: captures what the original jar's blg -> igg -> gcu movement path delivers. */
public final class MovementConsumerProbe extends gcu {
    public Object received;
    public MovementConsumerProbe() { super(false); }
    @Override public void a(mq value) { received = value; }
}
