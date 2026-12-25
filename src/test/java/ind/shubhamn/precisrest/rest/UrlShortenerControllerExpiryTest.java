package ind.shubhamn.precisrest.rest;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ind.shubhamn.precisrest.constants.ErrorCodes;
import ind.shubhamn.precisrest.exception.InvalidExpiryException;
import ind.shubhamn.precisrest.exception.UrlExpiredException;
import ind.shubhamn.precisrest.model.ShortenedUrl;
import ind.shubhamn.precisrest.service.UrlShortenerService;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public class UrlShortenerControllerExpiryTest {

    @Autowired private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @MockitoBean private UrlShortenerService urlShortenerService;

    @BeforeEach
    public void setup() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    public void createShortenedUrl_WithValidExpiresAt_ReturnsIsoUtcExpiresAt() throws Exception {
        Instant expiresAt =
                Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        ShortenedUrl entity = new ShortenedUrl("exp12345", "https://example.com");
        entity.setCreatedAt(Instant.now());
        entity.setExpiresAt(expiresAt);

        when(urlShortenerService.shortenUrl(
                        eq("https://example.com"), eq("exp12345"), eq(expiresAt)))
                .thenReturn(entity);

        String payload =
                "{\"longUrl\":\"https://example.com\",\"customAlias\":\"exp12345\",\"expiresAt\":\""
                        + expiresAt
                        + "\"}";

        mockMvc.perform(
                        post("/app/rest/shorten")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortUrl").value("exp12345"))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()));
    }

    @Test
    public void createShortenedUrl_WithInvalidExpiry_Returns400() throws Exception {
        Instant past = Instant.parse("2020-01-01T00:00:00Z");
        when(urlShortenerService.shortenUrl(eq("https://example.com"), isNull(), eq(past)))
                .thenThrow(
                        new InvalidExpiryException(
                                "Expiration time must be at least 1 minute in the future."));

        String payload =
                "{\"longUrl\":\"https://example.com\",\"expiresAt\":\"2020-01-01T00:00:00Z\"}";

        mockMvc.perform(
                        post("/app/rest/shorten")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(ErrorCodes.VALIDATION_ERROR))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    public void createShortenedUrl_WithMalformedExpiresAt_Returns400() throws Exception {
        String payload = "{\"longUrl\":\"https://example.com\",\"expiresAt\":\"not-a-timestamp\"}";

        mockMvc.perform(
                        post("/app/rest/shorten")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(ErrorCodes.VALIDATION_ERROR));
    }

    @Test
    public void getLongUrl_ExpiredPostAndGet_Returns410Gone() throws Exception {
        when(urlShortenerService.getLongUrl("exp12345"))
                .thenThrow(new UrlExpiredException("exp12345"));

        mockMvc.perform(
                        post("/app/rest/long")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"shortUrl\":\"exp12345\"}"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value(ErrorCodes.URL_EXPIRED))
                .andExpect(jsonPath("$.status").value(410));

        mockMvc.perform(get("/app/rest/long/exp12345"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value(ErrorCodes.URL_EXPIRED))
                .andExpect(jsonPath("$.status").value(410));
    }

    @Test
    public void getLongUrlByPath_ShortExpiryClampsCacheControl() throws Exception {
        ShortenedUrl entity = new ShortenedUrl("soon1234", "https://example.com");
        entity.setExpiresAt(Instant.now().plusSeconds(120));

        when(urlShortenerService.getLongUrl("soon1234")).thenReturn(entity);

        mockMvc.perform(get("/app/rest/long/soon1234"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("public")))
                .andExpect(header().string("Cache-Control", containsString("max-age=1")))
                .andExpect(header().string("Cache-Control", containsString("s-maxage=1")));
    }
}
