package ind.shubhamn.precisrest.exception;

/** Exception thrown when a requested shortened URL has expired. */
public class UrlExpiredException extends RuntimeException {

    private final String shortUrl;

    public UrlExpiredException(String shortUrl) {
        super("Short URL '" + shortUrl + "' has expired and is no longer available.");
        this.shortUrl = shortUrl;
    }

    public String getShortUrl() {
        return shortUrl;
    }
}
