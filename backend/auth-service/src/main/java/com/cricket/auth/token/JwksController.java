package com.cricket.auth.token;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The PUBLIC key, in the standard format. The gateway and main-service fetch it and check tokens themselves. */
@RestController
class JwksController {

    private final Map<String, Object> jwks;

    JwksController(RSAKey key) { this.jwks = new JWKSet(key.toPublicJWK()).toJSONObject(); }

    @GetMapping("/.well-known/jwks.json")
    Map<String, Object> jwks() { return jwks; }
}
