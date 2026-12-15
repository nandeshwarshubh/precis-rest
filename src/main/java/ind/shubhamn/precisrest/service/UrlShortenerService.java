package ind.shubhamn.precisrest.service;

import ind.shubhamn.precisrest.dao.UrlShortenerDAO;
import ind.shubhamn.precisrest.exception.ShortUrlAlreadyExistsException;
import ind.shubhamn.precisrest.model.ShortenedUrl;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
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
    private static final Pattern VALID_ALIAS_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{3,8}$");
    private static final Set<String> RESERVED_ALIASES = Set.of("api");
    private static final String RANDOM_ALNUM = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Autowired private UrlShortenerDAO urlShortenerDAO;

    /**
     * Shortens a URL with a custom alias or a SHA-256 hash (auto-generated alias)
     *
     * @param longUrl The URL to shorten
     * @param customAlias The custom alias to use as short URL (can be null for auto-generation)
     * @return The ShortenedUrl entity
     * @throws Exception if hashing fails
     * @throws ShortUrlAlreadyExistsException if the custom alias is already in use
     */
    public ShortenedUrl shortenUrl(String longUrl, String customAlias) throws Exception {
        logger.trace("shortenUrl called: longUrl={}, customAlias={}", longUrl, customAlias);

        logger.debug("Processing URL shortening: customAlias={}", customAlias);

        if (customAlias == null || customAlias.trim().isEmpty()) {
            logger.info("Generating auto-generated short URL using SHA-256 for: {}", longUrl);

            logger.debug("Computing SHA-256 hash for URL");

            byte[] encodedHash = getSHA256ByteArray(longUrl);
            ShortenedUrl shortenedUrl = new ShortenedUrl();
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(encodedHash);
            String shortUrl = encoded.substring(0, 8);

            logger.debug("Generated short URL: {}", shortUrl);

            shortenedUrl.setShortUrl(shortUrl);
            shortenedUrl.setLongUrl(longUrl);

            logger.info("Saving auto-generated shortened URL: {}", shortUrl);

            return saveShortenedUrl(shortenedUrl);
        }

        logger.info("Processing custom alias request: {}", customAlias);

        logger.debug("Checking if custom alias already exists: {}", customAlias);

        // Check if the custom alias already exists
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

        logger.info("Saving custom alias shortened URL: {}", customAlias);

        return saveShortenedUrl(shortenedUrl);
    }

    private byte[] getSHA256ByteArray(String longUrl) throws NoSuchAlgorithmException {
        logger.trace("Computing SHA-256 hash for: {}", longUrl);

        MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
        byte[] hash = messageDigest.digest(longUrl.getBytes(StandardCharsets.UTF_8));

        logger.trace("SHA-256 hash computed successfully");

        return hash;
    }

    private ShortenedUrl saveShortenedUrl(ShortenedUrl shortenedUrl) {
        logger.trace("Saving shortened URL to database: {}", shortenedUrl.getShortUrl());

        logger.debug(
                "Persisting URL mapping: {} -> {}",
                shortenedUrl.getShortUrl(),
                shortenedUrl.getLongUrl());

        ShortenedUrl saved = urlShortenerDAO.save(shortenedUrl);

        logger.info("Successfully saved shortened URL: {}", saved.getShortUrl());

        return saved;
    }

    /**
     * Retrieves the original long URL from a short URL
     *
     * @param shortUrl The short URL identifier
     * @return The ShortenedUrl entity
     * @throws NoSuchElementException if the short URL is not found
     */
    public ShortenedUrl getLongUrl(String shortUrl) {
        logger.trace("getLongUrl called: shortUrl={}", shortUrl);

        logger.debug("Looking up long URL for: {}", shortUrl);

        logger.info("Retrieving long URL for short URL: {}", shortUrl);

        Optional<ShortenedUrl> shortenedUrl = urlShortenerDAO.findByShortUrl(shortUrl);

        if (shortenedUrl.isEmpty()) {
            logger.warn("Short URL not found: {}", shortUrl);
        } else {
            logger.debug("Found long URL: {}", shortenedUrl.get().getLongUrl());
            logger.info("Successfully retrieved long URL for: {}", shortUrl);
        }

        return shortenedUrl.orElseThrow();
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
