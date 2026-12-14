package com.brewflock.platformservice.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.assertj.core.api.Assertions.assertThat;

class AccessTokenConfigTest {

    // Runs without a database, unlike IdentityIT: the check cannot disappear unnoticed
    @ParameterizedTest
    @CsvSource({"Bearer,false", "ID,true", "Refresh,true", "'',true"})
    void onlyAccessTokensPass(String type, boolean refused) {
        Jwt token = Jwt.withTokenValue("t").header("alg", "RS256").claim("typ", type).build();

        assertThat(new AccessTokenConfig().accessTokensOnly().validate(token).hasErrors()).isEqualTo(refused);
    }
}
