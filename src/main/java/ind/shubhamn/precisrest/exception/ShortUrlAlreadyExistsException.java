package ind.shubhamn.precisrest.exception;

import java.util.List;

public class ShortUrlAlreadyExistsException extends RuntimeException {

    private final List<String> suggestions;

    public ShortUrlAlreadyExistsException(String shortUrl) {
        this(shortUrl, List.of());
    }

    public ShortUrlAlreadyExistsException(String shortUrl, List<String> suggestions) {
        super("Short URL '" + shortUrl + "' is already in use. Please choose a different alias.");
        this.suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
    }

    public ShortUrlAlreadyExistsException(String shortUrl, Throwable cause) {
        super(
                "Short URL '" + shortUrl + "' is already in use. Please choose a different alias.",
                cause);
        this.suggestions = List.of();
    }

    public List<String> getSuggestions() {
        return suggestions;
    }
}
