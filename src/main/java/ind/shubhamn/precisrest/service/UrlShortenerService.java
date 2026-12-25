package ind.shubhamn.precisrest.service;

import ind.shubhamn.precisrest.config.ExpiryConfig;
import ind.shubhamn.precisrest.dao.UrlShortenerDAO;
import ind.shubhamn.precisrest.exception.InvalidExpiryException;
import ind.shubhamn.precisrest.exception.ShortUrlAlreadyExistsException;
import ind.shubhamn.precisrest.exception.UrlExpiredException;
import ind.shubhamn.precisrest.model.ShortenedUrl;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class UrlShortenerService {

    private static final Logger logger = LoggerFactory.getLogger(UrlShortenerService.class);

    private static final int MIN_ALIAS_LENGTH = 3;
    private static final int MAX_ALIAS_LENGTH = 8;
    private static final int SUGGESTION_COUNT = 3;
    private static final int MAX_SALT_ATTEMPTS = 10;
    private static final Pattern VALID_ALIAS_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{3,8}$");
    private static final Set<String> RESERVED_ALIASES = Set.of("api");
    private static final String RANDOM_ALNUM = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Autowired private UrlShortenerDAO urlShortenerDAO;

    @Autowired(required = false)
    private ExpiryConfig expiryConfig = new ExpiryConfig();

    @Autowired(required = false)
    private Clock clock = Clock.systemUTC();

    void setClock(Clock clock) {
        this.clock = clock;
    }

    void setExpiryConfig(ExpiryConfig expiryConfig) {
        this.expiryConfig = expiryConfig;
    }

    private Clock effectiveClock() {
        return clock != null ? clock : Clock.systemUTC();
    }

    private ExpiryConfig effectiveExpiryConfig() {
        return expiryConfig != null ? expiryConfig : new ExpiryConfig();
    }

    /**
     * Shortens a URL with a custom alias or a SHA-256 hash (auto-generated alias) without expiry.
     *
     * @param longUrl The URL to shorten
     * @param customAlias The custom alias to use as short URL (can be null for auto-generation)
     * @return The ShortenedUrl entity
     * @throws Exception if hashing fails
     * @throws ShortUrlAlreadyExistsException if the custom alias is already in use
     */
    public ShortenedUrl shortenUrl(String longUrl, String customAlias) throws Exception {
        return shortenUrl(longUrl, customAlias, null);
    }

    /**
     * Shortens a URL with an optional custom alias and optional expiration timestamp.
     *
     * @param longUrl The URL to shorten
     * @param customAlias The custom alias to use as short URL (can be null for auto-generation)
     * @param expiresAt Optional UTC expiration timestamp (null for never expires)
     * @return The ShortenedUrl entity
     * @throws Exception if hashing fails
     * @throws ShortUrlAlreadyExistsException if the custom alias is already in use (including
     *     expired tombstoned aliases)
     * @throws InvalidExpiryException if expiresAt is outside the configured bounds
     */
    public ShortenedUrl shortenUrl(String longUrl, String customAlias, Instant expiresAt)
            throws Exception {
        logger.trace(
                "shortenUrl called: longUrl={}, customAlias={}, expiresAt={}",
                longUrl,
                customAlias,
                expiresAt);

        validateExpiry(expiresAt);

        logger.debug(
                "Processing URL shortening: customAlias={}, expiresAt={}", customAlias, expiresAt);

        if (customAlias == null || customAlias.trim().isEmpty()) {
            logger.info("Generating auto-generated short URL using SHA-256 for: {}", longUrl);

            String shortUrl;
            if (expiresAt != null) {
                logger.debug("Explicit expiry requested; generating salted unique short URL");
                shortUrl = generateUniqueSaltedShortCode(longUrl, expiresAt);
            } else {
                shortUrl = computeShortCode(longUrl);
                if (RESERVED_ALIASES.contains(shortUrl.toLowerCase(Locale.ROOT))) {
                    shortUrl = generateUniqueSaltedShortCode(longUrl, null);
                } else {
                    Optional<ShortenedUrl> existing = urlShortenerDAO.findByShortUrl(shortUrl);
                    if (existing.isPresent()) {
                        ShortenedUrl found = existing.get();
                        if (found.getLongUrl().equals(longUrl) && found.getExpiresAt() == null) {
                            logger.info("Returning existing permanent shortened URL: {}", shortUrl);
                            return found;
                        }
                        logger.debug(
                                "Base hash {} conflicts with existing row; generating salted code",
                                shortUrl);
                        shortUrl = generateUniqueSaltedShortCode(longUrl, null);
                    }
                }
            }

            logger.debug("Generated short URL: {}", shortUrl);

            ShortenedUrl shortenedUrl = new ShortenedUrl();
            shortenedUrl.setShortUrl(shortUrl);
            shortenedUrl.setLongUrl(longUrl);
            shortenedUrl.setExpiresAt(expiresAt);

            logger.info("Saving auto-generated shortened URL: {}", shortUrl);

            return saveShortenedUrl(shortenedUrl);
        }

        logger.info("Processing custom alias request: {}", customAlias);

        logger.debug("Checking if custom alias already exists: {}", customAlias);

        // Check if the custom alias already exists (expired aliases stay tombstoned forever)
        Optional<ShortenedUrl> existing = urlShortenerDAO.findByShortUrl(customAlias);
        if (existing.isPresent()) {
            logger.warn("Custom alias already exists: {}", customAlias);
            List<String> suggestions = generateAvailableSuggestions(customAlias);
            throw new ShortUrlAlreadyExistsException(customAlias, suggestions);
        }

        logger.debug("Custom alias is available: {}", customAlias);

        // Create new shortened URL with custom alias
        ShortenedUrl shortenedUrl = new ShortenedUrl();
        shortenedUrl.setShortUrl(customAlias);
        shortenedUrl.setLongUrl(longUrl);
        shortenedUrl.setExpiresAt(expiresAt);

        logger.info("Saving custom alias shortened URL: {}", customAlias);

        return saveShortenedUrl(shortenedUrl);
    }

    private void validateExpiry(Instant expiresAt) {
        if (expiresAt == null) {
            return;
        }
        Instant now = effectiveClock().instant();
        ExpiryConfig config = effectiveExpiryConfig();
        Duration ttl = Duration.between(now, expiresAt);

        if (ttl.compareTo(config.getMinTtl()) < 0) {
            throw new InvalidExpiryException(
                    "Expiration time must be at least "
                            + formatDuration(config.getMinTtl())
                            + " in the future.");
        }
        if (ttl.compareTo(config.getMaxTtl()) > 0) {
            throw new InvalidExpiryException(
                    "Expiration time cannot exceed "
                            + formatDuration(config.getMaxTtl())
                            + " from now.");
        }
    }

    private String formatDuration(Duration duration) {
        if (duration.toDays() > 0 && duration.toHoursPart() == 0 && duration.toMinutesPart() == 0) {
            long days = duration.toDays();
            return days + (days == 1 ? " day" : " days");
        }
        if (duration.toHours() > 0 && duration.toMinutesPart() == 0) {
            long hours = duration.toHours();
            return hours + (hours == 1 ? " hour" : " hours");
        }
        if (duration.toMinutes() > 0 && duration.toSecondsPart() == 0) {
            long minutes = duration.toMinutes();
            return minutes + (minutes == 1 ? " minute" : " minutes");
        }
        long seconds = duration.toSeconds();
        return seconds + (seconds == 1 ? " second" : " seconds");
    }

    private String computeShortCode(String input) throws NoSuchAlgorithmException {
        byte[] encodedHash = getSHA256ByteArray(input);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(encodedHash);
        return encoded.substring(0, MAX_ALIAS_LENGTH);
    }

    private String generateUniqueSaltedShortCode(String longUrl, Instant expiresAt)
            throws NoSuchAlgorithmException {
        String expiryPart = expiresAt != null ? expiresAt.toString() : "permanent";
        for (int attempt = 0; attempt < MAX_SALT_ATTEMPTS; attempt++) {
            byte[] saltBytes = new byte[12];
            SECURE_RANDOM.nextBytes(saltBytes);
            String salt = Base64.getUrlEncoder().withoutPadding().encodeToString(saltBytes);
            String candidate = computeShortCode(longUrl + ":" + expiryPart + ":" + salt);
            if (!RESERVED_ALIASES.contains(candidate.toLowerCase(Locale.ROOT))
                    && urlShortenerDAO.findByShortUrl(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate a unique short URL");
    }

    private byte[] getSHA256ByteArray(String input) throws NoSuchAlgorithmException {
        logger.trace("Computing SHA-256 hash");

        MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
        byte[] hash = messageDigest.digest(input.getBytes(StandardCharsets.UTF_8));

        logger.trace("SHA-256 hash computed successfully");

        return hash;
    }

    private ShortenedUrl saveShortenedUrl(ShortenedUrl shortenedUrl) {
        logger.trace("Saving shortened URL to database: {}", shortenedUrl.getShortUrl());

        logger.debug(
                "Persisting URL mapping: {} -> {} (expiresAt={})",
                shortenedUrl.getShortUrl(),
                shortenedUrl.getLongUrl(),
                shortenedUrl.getExpiresAt());

        ShortenedUrl saved = urlShortenerDAO.save(shortenedUrl);

        logger.info("Successfully saved shortened URL: {}", saved.getShortUrl());

        return saved;
    }

    /**
     * Retrieves the original long URL from a short URL
     *
     * @param shortUrl The short URL identifier
     * @return The ShortenedUrl entity
     * @throws java.util.NoSuchElementException if the short URL is not found
     * @throws UrlExpiredException if the short URL has expired
     */
    public ShortenedUrl getLongUrl(String shortUrl) {
        logger.trace("getLongUrl called: shortUrl={}", shortUrl);

        logger.debug("Looking up long URL for: {}", shortUrl);

        logger.info("Retrieving long URL for short URL: {}", shortUrl);

        Optional<ShortenedUrl> shortenedUrl = urlShortenerDAO.findByShortUrl(shortUrl);

        if (shortenedUrl.isEmpty()) {
            logger.warn("Short URL not found: {}", shortUrl);
            return shortenedUrl.orElseThrow();
        }

        ShortenedUrl entity = shortenedUrl.get();
        if (entity.isExpired(effectiveClock().instant())) {
            logger.warn("Short URL has expired: {}", shortUrl);
            throw new UrlExpiredException(shortUrl);
        }

        logger.debug("Found long URL: {}", entity.getLongUrl());
        logger.info("Successfully retrieved long URL for: {}", shortUrl);

        return entity;
    }

    /**
     * Generates up to 3 available, valid (3-8 character) alias suggestions derived from the
     * conflicting alias, verified against the database in at most 2 batch queries.
     */
    private List<String> generateAvailableSuggestions(String requestedAlias) {
        String base = requestedAlias.replaceAll("[^a-zA-Z0-9_-]", "");
        if (base.isEmpty()) {
            base = "link";
        }

        String yy = String.format("%02d", Year.now().getValue() % 100);
        Set<String> firstBatch = new LinkedHashSet<>();
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, "-" + yy), requestedAlias);
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, "-v2"), requestedAlias);
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, "-2"), requestedAlias);
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, "2"), requestedAlias);
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, "3"), requestedAlias);
        addIfValidCandidate(firstBatch, buildSuffixedCandidate(base, yy), requestedAlias);
        if (base.length() <= MAX_ALIAS_LENGTH - 3) {
            addIfValidCandidate(firstBatch, "my-" + base, requestedAlias);
            addIfValidCandidate(firstBatch, "go-" + base, requestedAlias);
        }
        for (int i = 0; i < 4; i++) {
            addIfValidCandidate(
                    firstBatch, buildSuffixedCandidate(base, randomAlnum(2)), requestedAlias);
        }

        List<String> available = new ArrayList<>();
        Set<String> checked = new LinkedHashSet<>(firstBatch);
        collectAvailable(firstBatch, available);

        if (available.size() < SUGGESTION_COUNT) {
            Set<String> retryBatch = new LinkedHashSet<>();
            for (int i = 0; i < 12 && retryBatch.size() < 8; i++) {
                String candidate = buildSuffixedCandidate(base, randomAlnum(3));
                if (candidate != null && !checked.contains(candidate)) {
                    addIfValidCandidate(retryBatch, candidate, requestedAlias);
                }
            }
            collectAvailable(retryBatch, available);
        }

        return available;
    }

    private void collectAvailable(Set<String> candidates, List<String> available) {
        if (candidates.isEmpty() || available.size() >= SUGGESTION_COUNT) {
            return;
        }
        Set<String> taken = urlShortenerDAO.findExistingShortUrls(candidates);
        if (taken == null) {
            taken = Set.of();
        }
        for (String candidate : candidates) {
            if (!taken.contains(candidate)) {
                available.add(candidate);
                if (available.size() >= SUGGESTION_COUNT) {
                    return;
                }
            }
        }
    }

    private String buildSuffixedCandidate(String base, String suffix) {
        int maxBaseLen = MAX_ALIAS_LENGTH - suffix.length();
        if (maxBaseLen <= 0) {
            return null;
        }
        String prefix = base.length() > maxBaseLen ? base.substring(0, maxBaseLen) : base;
        if (suffix.startsWith("-") || suffix.startsWith("_")) {
            prefix = prefix.replaceAll("[-_]+$", "");
        }
        if (prefix.isEmpty()) {
            return null;
        }
        String candidate = prefix + suffix;
        return candidate.length() >= MIN_ALIAS_LENGTH && candidate.length() <= MAX_ALIAS_LENGTH
                ? candidate
                : null;
    }

    private void addIfValidCandidate(
            Set<String> candidates, String candidate, String requestedAlias) {
        if (candidate == null || candidate.equals(requestedAlias)) {
            return;
        }
        if (RESERVED_ALIASES.contains(candidate.toLowerCase(Locale.ROOT))) {
            return;
        }
        if (VALID_ALIAS_PATTERN.matcher(candidate).matches()) {
            candidates.add(candidate);
        }
    }

    private String randomAlnum(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(RANDOM_ALNUM.charAt(SECURE_RANDOM.nextInt(RANDOM_ALNUM.length())));
        }
        return sb.toString();
    }
}
