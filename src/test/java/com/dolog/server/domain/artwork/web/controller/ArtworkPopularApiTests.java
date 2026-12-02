package com.dolog.server.domain.artwork.web.controller;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@AutoConfigureMockMvc
class ArtworkPopularApiTests {

    @Autowired MockMvc mvc;
    @Autowired AccountRepository accounts;
    @Autowired ArtistRepository artists;
    @Autowired ArtworkRepository artworks;
    @Autowired EntityManager em;

    private Artist me;

    @BeforeEach
    void setUp() {
        me = artist("나작가");
        // 로컬 DB는 이전 수동 테스트/다른 세션에서 남은 조회수가 쌓여 있을 수 있어,
        // 인기 작품 랭킹(스코프 파라미터가 없는 전역 정렬)을 검증하기 전에 초기화해 테스트를 격리한다.
        // 트랜잭션 테스트라 각 테스트 종료 후 롤백되어 실제 데이터에는 영향이 없다.
        em.createNativeQuery("UPDATE artworks SET view_count = 0").executeUpdate();
        endRequest();
    }

    @Test
    @DisplayName("전체 누적 조회수(viewCount)가 많은 순으로 반환된다")
    void ordersByViewCountDescending() throws Exception {
        Artwork most = artworkOf("조회많음", 30);
        Artwork mid = artworkOf("조회중간", 20);
        Artwork least = artworkOf("조회적음", 10);
        endRequest();

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(most.getId().toString()))
                .andExpect(jsonPath("$.data[1].id").value(mid.getId().toString()))
                .andExpect(jsonPath("$.data[2].id").value(least.getId().toString()));
    }

    @Test
    @DisplayName("조회수가 동률이면 id 기준으로 순서가 고정된다")
    void tieBreaksById() throws Exception {
        Artwork a = artworkOf("동점A", 5);
        Artwork b = artworkOf("동점B", 5);
        endRequest();

        String idA = a.getId().toString();
        String idB = b.getId().toString();
        String first = idA.compareTo(idB) > 0 ? idA : idB;
        String second = first.equals(idA) ? idB : idA;

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(first))
                .andExpect(jsonPath("$.data[1].id").value(second));
    }

    @Test
    @DisplayName("조회수 기록 API로 쌓은 조회수도 그대로 랭킹에 반영된다")
    void realViewRecordingAffectsRanking() throws Exception {
        Artwork popular = artworkOf("인기작품", 0);
        Artwork lessPopular = artworkOf("비인기작품", 0);
        endRequest();

        mvc.perform(api(view(popular)).header("X-Visitor-Id", "vis_1"));
        mvc.perform(api(view(popular)).header("X-Visitor-Id", "vis_2"));
        mvc.perform(api(view(lessPopular)).header("X-Visitor-Id", "vis_1"));
        endRequest();

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(popular.getId().toString()))
                .andExpect(jsonPath("$.data[1].id").value(lessPopular.getId().toString()));
    }

    @Test
    @DisplayName("비공개(DRAFT)나 전시 전용 작품은 조회수가 있어도 빠진다")
    void excludesInvisibleArtworks() throws Exception {
        Artwork draft = artworkOf("비공개", ArtworkStatus.DRAFT, 100);
        Artwork exhibitionOnly = artworkOf("전시전용", 100);
        exhibitionOnly.updateExhibitionOnly(true);
        artworks.saveAndFlush(exhibitionOnly);
        Artwork visible = artworkOf("공개", 1);
        endRequest();

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", not(hasItem(draft.getId().toString()))))
                .andExpect(jsonPath("$.data[*].id", not(hasItem(exhibitionOnly.getId().toString()))))
                .andExpect(jsonPath("$.data[*].id", hasItem(visible.getId().toString())));
    }

    @Test
    @DisplayName("조회수가 0보다 큰 작품이 없으면 빈 배열을 반환한다 (조회수 0인 작품으로 채우지 않음)")
    void excludesZeroViewArtworksInsteadOfPadding() throws Exception {
        artworkOf("조회없음", 0);
        endRequest();

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    @DisplayName("조회수가 있는 공개 작품이 10개 미만이면 있는 만큼만 반환한다 (채우지 않음)")
    void returnsFewerThanTenWhenNotEnough() throws Exception {
        artworkOf("작품A", 3);
        artworkOf("작품B", 1);
        endRequest();

        mvc.perform(api(popular()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));
    }

    // ---------------- helpers ----------------

    private Account account(Role role) {
        return accounts.saveAndFlush(Account.builder().role(role).accountStatus(AccountStatus.ACTIVE).build());
    }

    private Artist artist(String name) {
        return artists.saveAndFlush(Artist.builder().account(account(Role.ARTIST_ADMIN)).nameKo(name).build());
    }

    private Artwork artworkOf(String title, long viewCount) {
        return artworkOf(title, ArtworkStatus.PUBLISHED, viewCount);
    }

    private Artwork artworkOf(String title, ArtworkStatus status, long viewCount) {
        Artwork artwork = Artwork.builder().title(title).category("회화").description("설명")
                .viewCount(viewCount).build();
        artwork.getArtworkArtistMaps().add(ArtworkArtistMap.builder()
                .artwork(artwork).artist(me).artistRole("").build());
        artwork.changeStatus(status);
        return artworks.saveAndFlush(artwork);
    }

    private MockHttpServletRequestBuilder popular() {
        return get("/api/artworks/popular");
    }

    private MockHttpServletRequestBuilder view(Artwork artwork) {
        return post("/api/artworks/{id}/views", artwork.getId());
    }

    private MockHttpServletRequestBuilder api(MockHttpServletRequestBuilder builder) {
        return builder.contextPath("/api");
    }

    // 실제 요청은 요청마다 커밋되므로 테스트에서도 요청 사이에 flush/clear 로 맞춘다.
    private void endRequest() {
        em.flush();
        em.clear();
    }
}
