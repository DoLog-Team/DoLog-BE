package com.dolog.server.domain.artwork.service.artist;


import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.exception.artistError.ArtistAccountNotEligibleException;
import com.dolog.server.domain.artist.exception.artistError.ArtistAccountNotFoundException;
import com.dolog.server.domain.artist.service.ArtistProfileProvisionService;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkAccountLinkRequest;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkArtistMappingRequest;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkArtistRoleRequest;
import com.dolog.server.domain.artwork.support.ArtworkValidator;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionArtistMap;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.repository.ExhibitionArtistMapRepository;
import com.dolog.server.domain.artwork.web.dto.response.ArtworkArtistMappingResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import com.dolog.server.domain.artist.entity.ArtistProfile;
import com.dolog.server.domain.artist.exception.artistProfileError.ArtistProfileNotFoundException;
import com.dolog.server.domain.artist.repository.ArtistProfileRepository;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.exception.ArtworkErrorCode;
import com.dolog.server.domain.artwork.exception.ArtworkException;
import com.dolog.server.domain.artwork.repository.ArtworkArtistMapRepository;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class ArtworkArtistServiceImpl implements ArtworkArtistService {
    private final ArtworkRepository artworkRepository;
    private final ArtistProfileRepository artistProfileRepository;
    private final ArtworkArtistMapRepository artworkArtistMapRepository;
    private final ArtworkValidator artworkValidator;
    private final ExhibitionArtistMapRepository exhibitionArtistMapRepository;
    private final AccountRepository accountRepository;
    private final ArtistProfileProvisionService artistProfileProvisionService;

    // 공동 작가의 공통 프로필을 연결해야 해서 출품된 작품에만 등록할 수 있다.
    // 작가는 전시 필수 항목이 아니라서 작가 연결이 바뀌어도 공개 상태는 다시 검사하지 않는다.
    @Override
    public ArtworkArtistMappingResponse createArtistMapping(
            UUID accountId, UUID artworkId, ArtworkArtistMappingRequest request) {

        Artist me = artworkValidator.getLoginArtist(accountId);
        Artwork artwork = artworkValidator.getOwnedArtwork(artworkId, me);

        if (artwork.getExhibition() == null) {
            throw new ArtworkException(ArtworkErrorCode.ARTWORK_NOT_SUBMITTED);
        }

        ArtistProfile profile = artistProfileRepository.findById(request.getArtistProfileId())
                .orElseThrow(ArtistProfileNotFoundException::new);

        if (!isJoined(
                artwork.getExhibition().getId(),
                profile.getArtist().getId()
        )) {
            throw new ArtworkException(ArtworkErrorCode.CO_ARTIST_NOT_IN_EXHIBITION);
        }

        if (artwork.isLinkedTo(profile.getArtist().getId())) {
            throw new ArtworkException(ArtworkErrorCode.CO_ARTIST_ALREADY_LINKED);
        }

        ArtworkArtistMap map = ArtworkArtistMap.builder()
                .artwork(artwork)
                .artist(profile.getArtist())
                .artistProfile(profile)
                .artistRole(request.getArtistRole().trim())
                .build();
        artwork.getArtworkArtistMaps().add(map);

        return ArtworkArtistMappingResponse.of(artworkArtistMapRepository.saveAndFlush(map));
    }

    /** 작품 ID 목록으로 작품별 작가명을 Map으로 반환
     * - 작가가 여러 명이면 ", "로 합쳐서 반환 (ex. "홍길동, 김철수")
     * - key: artworkId, value: 작가명 */
    public Map<UUID, String> fetchArtistMap(List<UUID> artworkIds) {
        // ArtworkArtistMap 조회 시 ArtistProfile도 같이 fetch join 하도록 Repository를 구성하는 것이 좋습니다.
        List<ArtworkArtistMap> artistMaps = artworkArtistMapRepository.findByArtworkIdIn(artworkIds);

        return artistMaps.stream()
                .collect(Collectors.groupingBy(
                        aam -> aam.getArtwork().getId(),
                        Collectors.mapping(
                                aam -> java.util.Objects.toString(aam.getProfileNameKo(), "이름 미등록"),
                                Collectors.joining(", ")
                        )
                ));
    }

    @Override
    public ArtworkArtistMappingResponse updateArtistMapping(
            UUID accountId, UUID artworkId, UUID artistId, ArtworkArtistRoleRequest request) {

        ArtworkArtistMap map = getOwnedMapping(accountId, artworkId, artistId);
        map.updateRole(request.artistRole().trim());

        return ArtworkArtistMappingResponse.of(map);
    }

    // 작가 연결이 하나도 없으면 아무도 작품을 관리할 수 없어서 마지막 연결은 지우지 않는다.
    @Override
    public void deleteArtistMapping(UUID accountId, UUID artworkId, UUID artistId) {

        ArtworkArtistMap map = getOwnedMapping(accountId, artworkId, artistId);

        if (map.getArtwork().getArtworkArtistMaps().size() <= 1) {
            throw new ArtworkException(ArtworkErrorCode.LAST_ARTIST_CANNOT_BE_REMOVED);
        }

        map.getArtwork().getArtworkArtistMaps().remove(map);
    }

    private ArtworkArtistMap getOwnedMapping(UUID accountId, UUID artworkId, UUID artistId) {

        Artist me = artworkValidator.getLoginArtist(accountId);
        artworkValidator.getOwnedArtwork(artworkId, me);

        return artworkArtistMapRepository.findByArtworkIdAndArtistId(artworkId, artistId)
                .orElseThrow(() -> new ArtworkException(ArtworkErrorCode.ARTWORK_ARTIST_MAPPING_NOT_FOUND));
    }

    // 로그인이 없던 v1 작품을 관리자가 v2 작가 계정으로 옮긴다. 역할은 유지하고 작가·프로필만 바꾼다.
    // 계정 있는 작가의 매핑은 남의 작품을 뺏는 셈이라 막는다.
    // 작품이 속한 전시에는 관리자 직접 추가와 같이 계정 작가를 JOINED로 넣는다.
    @Override
    public void linkArtworksToAccount(ArtworkAccountLinkRequest request) {

        Account account = accountRepository.findByIdForUpdate(request.accountId())
                .orElseThrow(ArtistAccountNotFoundException::new);
        if (account.getRole() != Role.ARTIST_ADMIN || account.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new ArtistAccountNotEligibleException();
        }
        Artist target = artworkValidator.getLoginArtist(account.getId());
        ArtistProfile profile = artistProfileProvisionService.ensureProfile(target);

        for (ArtworkAccountLinkRequest.Item item : request.artworks().stream().distinct().toList()) {
            // 다른 계정으로 같은 작품을 동시에 연결하면 뒤 요청이 앞 요청을 덮어쓰므로 매핑 행을 잠근다.
            ArtworkArtistMap map = artworkArtistMapRepository.findByArtworkIdAndArtistIdForUpdate(item.artworkId(), item.artistId())
                    .orElseThrow(() -> new ArtworkException(ArtworkErrorCode.ARTWORK_ARTIST_MAPPING_NOT_FOUND));
            if (map.getArtist().getAccount() != null) {
                throw new ArtworkException(ArtworkErrorCode.ARTIST_ALREADY_HAS_ACCOUNT);
            }
            if (map.getArtwork().isLinkedTo(target.getId())) {
                throw new ArtworkException(ArtworkErrorCode.CO_ARTIST_ALREADY_LINKED);
            }
            map.updateArtistProfile(target, profile, null);
            joinExhibition(map.getArtwork().getExhibition(), target);
        }
    }

    private void joinExhibition(Exhibition exhibition, Artist artist) {
        if (exhibition == null || exhibition.isDeleted()) {
            return;
        }
        exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(exhibition.getId(), artist.getId())
                .ifPresentOrElse(
                        // 기존 참여 이력은 UNIQUE 제약 때문에 새 행을 만들지 않고 복구한다.
                        joined -> joined.updateStatus(ExhibitionArtistStatus.JOINED),
                        () -> exhibitionArtistMapRepository.save(ExhibitionArtistMap.builder()
                                .exhibition(exhibition)
                                .artist(artist)
                                .status(ExhibitionArtistStatus.JOINED)
                                .build()));
    }

    private boolean isJoined(UUID exhibitionId, UUID artistId) {
        return exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatus(
                        exhibitionId,
                        artistId,
                        ExhibitionArtistStatus.JOINED
                );
    }

    // 통합 수정용: 요청한 공통 프로필 목록으로 작가 연결을 맞춘다.
    // 새로 붙이는 작가는 해당 전시에 참여 중(JOINED)이어야 한다.
    // 이미 연결된 작가는 제외(REMOVED)됐어도 크레딧으로 남길 수 있게 참여 상태를 보지 않는다.
    @Override
    public void syncArtistProfiles(Artwork artwork, UUID exhibitionId, List<UUID> profileIds, Map<UUID, String> artistRoles) {

        Map<UUID, String> roles = artistRoles == null ? Map.of() : artistRoles.entrySet().stream()
                .filter(entry -> entry.getValue() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().trim()));
        List<UUID> distinctIds = profileIds.stream().distinct().toList();
        List<ArtistProfile> profiles = artistProfileRepository.findAllById(distinctIds);

        boolean invalid = profiles.size() != distinctIds.size()
                || profiles.stream().map(profile -> profile.getArtist().getId()).distinct().count() != profiles.size()
                || profiles.stream().anyMatch(profile ->
                        !artwork.isLinkedTo(profile.getArtist().getId())
                                && !isJoined(
                                exhibitionId,
                                profile.getArtist().getId()
                        ));
        if (invalid) {
            throw new ArtworkException(ArtworkErrorCode.CO_ARTIST_NOT_IN_EXHIBITION);
        }

        Map<UUID, ArtistProfile> profileByArtist = profiles.stream()
                .collect(Collectors.toMap(profile -> profile.getArtist().getId(), profile -> profile));

        // 빠진 작가는 연결 해제, 남은 작가는 프로필과 역할만 갱신 (지웠다 다시 넣지 않는다)
        artwork.getArtworkArtistMaps().removeIf(map -> !profileByArtist.containsKey(map.getArtist().getId()));
        artwork.getArtworkArtistMaps().forEach(map -> {
            ArtistProfile profile = profileByArtist.remove(map.getArtist().getId());
            map.linkProfile(profile);
            if (roles.get(profile.getId()) != null) {
                map.updateRole(roles.get(profile.getId()));
            }
        });
        profileByArtist.values().forEach(profile -> artwork.getArtworkArtistMaps().add(ArtworkArtistMap.builder()
                .artwork(artwork)
                .artist(profile.getArtist())
                .artistProfile(profile)
                .artistRole(roles.getOrDefault(profile.getId(), ""))
                .build()));
    }
}
