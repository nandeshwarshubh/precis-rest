package ind.shubhamn.precisrest.exception;

/** Exception thrown when a requested URL expiration timestamp is invalid or out of bounds. */
public class InvalidExpiryException extends RuntimeException {

    public InvalidExpiryException(String message) {
        super(message);
    }
}
