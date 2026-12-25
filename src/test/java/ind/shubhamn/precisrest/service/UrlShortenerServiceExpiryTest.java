package ind.shubhamn.precisrest.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ind.shubhamn.precisrest.config.ExpiryConfig;
import ind.shubhamn.precisrest.dao.UrlShortenerDAO;
import ind.shubhamn.precisrest.exception.InvalidExpiryException;
import ind.shubhamn.precisrest.exception.ShortUrlAlreadyExistsException;
import ind.shubhamn.precisrest.exception.UrlExpiredException;
import ind.shubhamn.precisrest.model.ShortenedUrl;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

public class UrlShortenerServiceExpiryTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-25T12:00:00Z");

    @InjectMocks private UrlShortenerService urlShortenerService;

    @Mock private UrlShortenerDAO urlShortenerDAO;

    @BeforeEach
    public void setup() {
        MockitoAnnotations.openMocks(this);
        urlShortenerService.setClock(Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        ExpiryConfig config = new ExpiryConfig();
        config.setMinTtl(Duration.ofMinutes(1));
        config.setMaxTtl(Duration.ofDays(365));
        urlShortenerService.setExpiryConfig(config);
    }

    @Test
    public void shortenUrl_WithExpiryAndNoAlias_GeneratesSaltedUniqueCode() throws Exception {
        String longUrl = "https://www.example.com/promo";
        Instant expiresAt = FIXED_NOW.plus(Duration.ofHours(2));

        when(urlShortenerDAO.findByShortUrl(any())).thenReturn(Optional.empty());
        when(urlShortenerDAO.save(any(ShortenedUrl.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ShortenedUrl permanent = urlShortenerService.shortenUrl(longUrl, null, null);
        ShortenedUrl expiring1 = urlShortenerService.shortenUrl(longUrl, null, expiresAt);
        ShortenedUrl expiring2 = urlShortenerService.shortenUrl(longUrl, null, expiresAt);

        assertEquals(8, expiring1.getShortUrl().length());
        assertEquals(expiresAt, expiring1.getExpiresAt());
        assertNotEquals(permanent.getShortUrl(), expiring1.getShortUrl());
        assertNotEquals(expiring1.getShortUrl(), expiring2.getShortUrl());
    }

    @Test
    public void shortenUrl_PermanentAutoHashConflictsWithExpiringRow_GeneratesSaltedCode()
            throws Exception {
        String longUrl = "https://www.example.com/article";
        when(urlShortenerDAO.save(any(ShortenedUrl.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ShortenedUrl baseline = urlShortenerService.shortenUrl(longUrl, null, null);
        String baseHash = baseline.getShortUrl();

        ShortenedUrl conflictingRow = new ShortenedUrl(baseHash, longUrl);
        conflictingRow.setExpiresAt(FIXED_NOW.plus(Duration.ofHours(1)));

        when(urlShortenerDAO.findByShortUrl(baseHash)).thenReturn(Optional.of(conflictingRow));
        when(urlShortenerDAO.findByShortUrl(argThat(code -> !baseHash.equals(code))))
                .thenReturn(Optional.empty());

        ShortenedUrl result = urlShortenerService.shortenUrl(longUrl, null, null);

        assertNotEquals(baseHash, result.getShortUrl());
        assertNull(result.getExpiresAt());
        assertEquals(longUrl, result.getLongUrl());
    }

    @Test
    public void shortenUrl_PermanentAutoHashMatchesExistingPermanentRow_ReturnsExisting()
            throws Exception {
        String longUrl = "https://www.example.com/stable";
        when(urlShortenerDAO.save(any(ShortenedUrl.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        ShortenedUrl baseline = urlShortenerService.shortenUrl(longUrl, null, null);
        clearInvocations(urlShortenerDAO);

        when(urlShortenerDAO.findByShortUrl(baseline.getShortUrl()))
                .thenReturn(Optional.of(baseline));

        ShortenedUrl result = urlShortenerService.shortenUrl(longUrl, null, null);

        assertSame(baseline, result);
        verify(urlShortenerDAO, never()).save(any());
    }

    @Test
    public void shortenUrl_ExpiredCustomAliasStaysTombstonedForever() {
        String alias = "oldlink";
        ShortenedUrl expired = new ShortenedUrl(alias, "https://old.example.com");
        expired.setExpiresAt(FIXED_NOW.minus(Duration.ofDays(30)));

        when(urlShortenerDAO.findByShortUrl(alias)).thenReturn(Optional.of(expired));
        when(urlShortenerDAO.findExistingShortUrls(any())).thenReturn(Set.of());

        ShortUrlAlreadyExistsException ex =
                assertThrows(
                        ShortUrlAlreadyExistsException.class,
                        () ->
                                urlShortenerService.shortenUrl(
                                        "https://new.example.com",
                                        alias,
                                        FIXED_NOW.plus(Duration.ofDays(1))));

        assertTrue(ex.getMessage().contains(alias));
        assertFalse(ex.getSuggestions().isEmpty());
        verify(urlShortenerDAO, never()).save(any());
    }

    @Test
    public void shortenUrl_InvalidExpiryBounds_ThrowsInvalidExpiryException() {
        Instant inPast = FIXED_NOW.minus(Duration.ofSeconds(10));
        Instant tooSoon = FIXED_NOW.plus(Duration.ofSeconds(30));
        Instant tooFar = FIXED_NOW.plus(Duration.ofDays(366));

        assertThrows(
                InvalidExpiryException.class,
                () -> urlShortenerService.shortenUrl("https://example.com", null, inPast));
        assertThrows(
                InvalidExpiryException.class,
                () -> urlShortenerService.shortenUrl("https://example.com", null, tooSoon));
        assertThrows(
                InvalidExpiryException.class,
                () -> urlShortenerService.shortenUrl("https://example.com", null, tooFar));

        verify(urlShortenerDAO, never()).save(any());
    }

    @Test
    public void getLongUrl_ActiveAndExpiredBoundaryChecks() {
        ShortenedUrl active = new ShortenedUrl("active1", "https://active.example.com");
        active.setExpiresAt(FIXED_NOW.plusSeconds(1));
        when(urlShortenerDAO.findByShortUrl("active1")).thenReturn(Optional.of(active));

        assertEquals(active, urlShortenerService.getLongUrl("active1"));

        ShortenedUrl exactBoundary = new ShortenedUrl("bound1", "https://bound.example.com");
        exactBoundary.setExpiresAt(FIXED_NOW);
        when(urlShortenerDAO.findByShortUrl("bound1")).thenReturn(Optional.of(exactBoundary));

        assertThrows(UrlExpiredException.class, () -> urlShortenerService.getLongUrl("bound1"));

        ShortenedUrl past = new ShortenedUrl("expired1", "https://expired.example.com");
        past.setExpiresAt(FIXED_NOW.minusSeconds(60));
        when(urlShortenerDAO.findByShortUrl("expired1")).thenReturn(Optional.of(past));

        assertThrows(UrlExpiredException.class, () -> urlShortenerService.getLongUrl("expired1"));
    }
}
