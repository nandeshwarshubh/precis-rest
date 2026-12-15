package ind.shubhamn.precisrest.dao;

import ind.shubhamn.precisrest.model.ShortenedUrl;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UrlShortenerDAO extends JpaRepository<ShortenedUrl, String> {
    Optional<ShortenedUrl> findByShortUrl(String shortUrl);

    @Query("SELECT s.shortUrl FROM ShortenedUrl s WHERE s.shortUrl IN :shortUrls")
    Set<String> findExistingShortUrls(@Param("shortUrls") Collection<String> shortUrls);
}
