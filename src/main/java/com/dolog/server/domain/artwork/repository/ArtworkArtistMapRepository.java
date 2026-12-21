package com.dolog.server.domain.artwork.repository;

import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ArtworkArtistMapRepository extends JpaRepository<ArtworkArtistMap, Long> {

    @Query("SELECT aam FROM ArtworkArtistMap aam " +
            "JOIN FETCH aam.artist " +
            "WHERE aam.artwork.id IN :artworkIds")
    List<ArtworkArtistMap> findByArtworkIdIn(@Param("artworkIds") List<UUID> artworkIds);

    boolean existsByArtistId(UUID artistId);

    Optional<ArtworkArtistMap> findByArtworkIdAndArtistId(UUID artworkId, UUID artistId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select aam from ArtworkArtistMap aam where aam.artwork.id = :artworkId and aam.artist.id = :artistId")
    Optional<ArtworkArtistMap> findByArtworkIdAndArtistIdForUpdate(@Param("artworkId") UUID artworkId, @Param("artistId") UUID artistId);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update ArtworkArtistMap m set m.deletedAt = :at, m.updatedAt = :at where m.artwork.id = :id and m.deletedAt is null")
    void hideByArtworkId(@org.springframework.data.repository.query.Param("id") java.util.UUID id,
                        @org.springframework.data.repository.query.Param("at") java.time.LocalDateTime at);


    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update ArtworkArtistMap e set e.deletedAt = :at, e.updatedAt = :at where e.artist.id = :id and e.deletedAt is null")
    void hideByArtistId(@org.springframework.data.repository.query.Param("id") java.util.UUID id,
            @org.springframework.data.repository.query.Param("at") java.time.LocalDateTime at);

}
