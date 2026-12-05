package com.dolog.server.domain.account.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.artist.service.ArtistProfileProvisionService;
import com.dolog.server.domain.account.entity.RefreshToken;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.SocialProvider;
import com.dolog.server.domain.account.exception.SocialLoginErrorCode;
import com.dolog.server.global.exception.BaseException;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.account.web.dto.response.ExhibitionLoginResponse;
import com.dolog.server.global.jwt.JwtUserDetailsService;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.account.repository.RefreshTokenRepository;
import com.dolog.server.domain.account.web.dto.response.LoginResponse;
import com.dolog.server.domain.account.web.dto.response.TokenResponse;
import com.dolog.server.domain.account.web.dto.response.SocialLoginResponse;
import com.dolog.server.global.exception.jwt.JwtInvalidException;
import com.dolog.server.global.jwt.JwtTokenProvider;
import com.dolog.server.domain.account.exception.InvalidLoginException;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Optional;
import java.util.UUID;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final AccountRepository accountRepository;
    private final ArtistRepository artistRepository;
    private final ArtistProfileProvisionService artistProfileProvisionService;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final ExhibitionRepository exhibitionRepository;
    private final JwtUserDetailsService userDetailsService;
    private final TermsAgreementService termsAgreementService;
    private final ExhibitionLoginAttemptLimiter exhibitionLoginAttemptLimiter;

    @Override
    @Transactional
    public LoginResponse login(String email, String password) {
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            throw new InvalidLoginException();
        }
        Account account = accountRepository.findByEmail(email)
                .orElseThrow(InvalidLoginException::new);

        if (account.getRole() != Role.DOLOG_ADMIN || account.getPassword() == null
                || !passwordEncoder.matches(password, account.getPassword())) {
            throw new InvalidLoginException();
        }
        return issueTokens(account);
    }

    @Override
    @Transactional
    public ExhibitionLoginResponse loginExhibition(String entryCode, String clientIp) {
        exhibitionLoginAttemptLimiter.requireNotLocked(clientIp);
        var exhibition = Optional.ofNullable(entryCode)
                .filter(code -> code.matches("[2-9A-HJ-KM-NP-Za-hj-km-np-z]{8}"))
                .flatMap(code -> exhibitionRepository.findByEntryCodeAndDeletedAtIsNull(code.toUpperCase(Locale.ROOT)))
                .filter(found -> found.getAccount().getRole() == Role.EXHIBITION_ADMIN)
                .orElse(null);
        if (exhibition == null) {
            // 5번째 실패에서는 제한 오류를 던진다.
            exhibitionLoginAttemptLimiter.recordFailure(clientIp);
            throw new ExhibitionException(ExhibitionErrorCode.ENTRY_CODE_INVALID);
        }
        exhibition.requireEntryCodeValid();
        exhibitionLoginAttemptLimiter.reset(clientIp);
        Account account = exhibition.getAccount();
        var tokens = issueTokens(account);
        return new ExhibitionLoginResponse(exhibition.getId(),
                termsAgreementService.needsAgreement(account.getId()), account.getRole(),
                tokens.getAccessToken(), tokens.getRefreshToken());
    }

    @Override
    @Transactional
    public SocialLoginResponse socialLogin(SocialProvider provider, SocialProfile profile) {
        var existing = accountRepository.findBySocialProviderAndSocialProviderId(provider.name(), profile.providerId());
        boolean isFirstLogin = existing.isEmpty();
        Account account = existing.orElseGet(() -> {
            if (profile.email() != null && accountRepository.existsByEmail(profile.email())) {
                throw new BaseException(SocialLoginErrorCode.EMAIL_ALREADY_LINKED);
            }
            try {
                return accountRepository.saveAndFlush(Account.builder()
                        .email(profile.email()).socialProvider(provider.name()).socialProviderId(profile.providerId())
                        .role(Role.ARTIST_ADMIN).accountStatus(AccountStatus.ACTIVE).build());
            } catch (DataIntegrityViolationException e) {
                for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                    if (cause instanceof ConstraintViolationException violation) {
                        String constraint = violation.getConstraintName();
                        // V1의 accounts.email UNIQUE. MySQL은 테이블 이름을 붙여 반환할 수도 있다.
                        if ("UKn7ihswpy07ci568w34q0oi8he".equals(constraint)
                                || "accounts.UKn7ihswpy07ci568w34q0oi8he".equals(constraint)) {
                            throw new BaseException(SocialLoginErrorCode.EMAIL_ALREADY_LINKED);
                        }
                    }
                }
                throw e;
            }
        });
        if (account.getRole() != Role.ARTIST_ADMIN) {
            throw new BaseException(SocialLoginErrorCode.TARGET_ROLE_NOT_ALLOWED);
        }
        boolean needsTermsAgreement = termsAgreementService.needsAgreement(account.getId());
        var tokens = issueTokens(account);
        Account lockedAccount = accountRepository.findByIdForUpdate(account.getId())
                .orElseThrow(JwtInvalidException::new);
        if (artistRepository.findByAccountIdIncludingDeleted(account.getId()).isEmpty()) {
            // 소셜 이름을 국문 성명 초기값으로 쓴다. ensureProfile이 공통 프로필로 복사한다.
            String socialName = profile.name() == null || profile.name().isBlank() ? null : profile.name().trim();
            if (socialName != null && socialName.length() > 100) socialName = socialName.substring(0, 100);
            Artist artist = Artist.builder().account(lockedAccount).nameKo(socialName).build();
            artistRepository.save(artist);
            artistProfileProvisionService.ensureProfile(artist);
        }
        return new SocialLoginResponse(isFirstLogin, needsTermsAgreement,
                new SocialLoginResponse.Profile(profile.name(), account.getEmail()), account.getRole(),
                tokens.getAccessToken(), tokens.getRefreshToken());
    }

    @Transactional
    public LoginResponse issueTokens(Account account) {
        userDetailsService.requireAvailable(account);

        // JWT 토큰 발급
        String refreshToken = jwtTokenProvider.createRefreshToken(account.getId());

        // 로그인마다 별도 세션을 생성한다.
        RefreshToken session = refreshTokenRepository.save(RefreshToken.builder()
                .account(account)
                .token(refreshToken)
                .build());
        String accessToken = jwtTokenProvider.createAccessToken(account.getId(), session.getId());

        return LoginResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
    }


    @Override
    @Transactional(readOnly = true)
    public TokenResponse refresh(String refreshToken) {

        UUID accountId = jwtTokenProvider.parseRefreshToken(refreshToken);

        // 서버에 남아 있는 세션인지 확인한다.
        RefreshToken savedRefreshToken = refreshTokenRepository.findByToken(refreshToken)
                .orElseThrow(JwtInvalidException::new);

        Account account = savedRefreshToken.getAccount();
        if (!refreshToken.equals(savedRefreshToken.getToken()) || !accountId.equals(account.getId())) {
            throw new JwtInvalidException();
        }
        userDetailsService.requireAvailable(account);

        // 4. 검증 완료 후 새로운 access token 발급
        String newAccessToken = jwtTokenProvider.createAccessToken(accountId, savedRefreshToken.getId());

        return TokenResponse.builder()
                .accessToken(newAccessToken)
                .build();
    }

    @Override
    @Transactional
    public void logout(UUID accountId, long sessionId) {
        refreshTokenRepository.deleteByIdAndAccountId(sessionId, accountId);
    }
}
