package com.dolog.server.domain.artwork.entity;

import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.entity.ArtistProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArtworkArtistMapTest {

    @Test
    @DisplayName("매핑에 프로필이 없으면 작가의 대표 프로필을 쓴다")
    void fallsBackToArtistProfile() {
        ArtistProfile profile = ArtistProfile.builder().nameKo("김홍도").profileImg("img").build();
        ArtworkArtistMap map = ArtworkArtistMap.builder()
                .artist(Artist.builder().profile(profile).build())
                .build();

        assertSame(profile, map.getResolvedProfile());
        assertEquals("김홍도", map.getProfileNameKo());
    }

    @Test
    @DisplayName("매핑에 프로필이 있으면 그 프로필을 쓴다")
    void prefersMappedProfile() {
        ArtistProfile mapped = ArtistProfile.builder().nameKo("공동명의").build();
        ArtworkArtistMap map = ArtworkArtistMap.builder()
                .artist(Artist.builder().profile(ArtistProfile.builder().nameKo("김홍도").build()).build())
                .artistProfile(mapped)
                .build();

        assertSame(mapped, map.getResolvedProfile());
    }

    @Test
    @DisplayName("둘 다 없으면 null")
    void noProfile() {
        ArtworkArtistMap map = ArtworkArtistMap.builder().artist(Artist.builder().build()).build();

        assertNull(map.getResolvedProfile());
        assertNull(map.getProfileNameKo());
    }
}
