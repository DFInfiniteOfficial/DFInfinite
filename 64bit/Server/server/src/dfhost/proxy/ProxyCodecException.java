package dfhost.proxy;

/** Thrown when an object cannot be encoded or a payload cannot be decoded. */
public class ProxyCodecException extends Exception {
    private static final long serialVersionUID = 1L;

    public ProxyCodecException(String message) {
        super(message);
    }

    public ProxyCodecException(String message, Throwable cause) {
        super(message, cause);
    }
}
