package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.regbridge.core.testsupport.HttpLogins;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApiKeysTest {

	private static final String SECRET = "SYNTHETIC-demo-key-not-secret-0123456789abc";
	private static final String A43 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";

	@Test
	void theDemoKeyParsesAndItsHashIsTheSeeds() {
		ApiKeys.Parsed parsed = ApiKeys.parse(HttpLogins.DEMO_API_KEY);
		assertThat(parsed).isEqualTo(new ApiKeys.Parsed("demoaisvc001", SECRET));
		assertThat(ApiKeys.hash(parsed.secret()))
				.isEqualTo("51d4685e019194710079c6d6ac65208ef306d68ef1aea992f9b2ee6c1279c6a7");
	}

	@ParameterizedTest
	@ValueSource(strings = { "rbk_abcdefghij12_" + A43, "rbk_000000000000_a-_Z9a-_Z9a-_Z9a-_Z9a-_Z9a-_Z9a-_Z9a-_Z9abc",
			"  rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc  " })
	void matchingKeys(String key) {
		assertThat(A43).hasSize(43);
		assertThat(ApiKeys.parse(key)).isNotNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "rbk_", "rbk_ABCDEFGHIJ12_" + A43, "rbk_abcdefghij1_" + A43,
			"rbk_abcdefghij123_" + A43, "rbk_abcdefghij12_A" + A43, "rbk_abcdefghij12_" + A43 + "=",
			"rbk_abcdefghij12_+" + A43, "xyz_abcdefghij12_" + A43, "rbk-abcdefghij12-" + A43,
			"rbk_abcdefghij12\n_" + A43, "rbk_abcdefghij12__" + A43, "rbk_abcdefghij12_" + A43 + " x" })
	void nonMatchingKeys(String key) {
		assertThat(ApiKeys.parse(key)).isNull();
	}

	@Test
	void aSecretOneCharacterShortDoesNotMatch() {
		assertThat(ApiKeys.parse("rbk_abcdefghij12_" + A43.substring(1))).isNull();
	}

	@Test
	void nullIsNotAKey() {
		assertThat(ApiKeys.parse(null)).isNull();
	}

	@Test
	void generatedKeysHaveTheFormatAndTheirHashIsTheSecretsHash() {
		ApiKeys.NewKey key = ApiKeys.generate();
		ApiKeys.Parsed parsed = ApiKeys.parse(key.key());
		assertThat(parsed).isNotNull();
		assertThat(parsed.keyId()).isEqualTo(key.keyId());
		assertThat(key.secretHash()).isEqualTo(ApiKeys.hash(parsed.secret())).matches("[0-9a-f]{64}");
		assertThat(ApiKeys.generate().key()).isNotEqualTo(key.key());
	}

	@Test
	void sameHashComparesExactly() {
		String hash = ApiKeys.hash(SECRET);
		assertThat(ApiKeys.sameHash(hash, ApiKeys.hash(SECRET))).isTrue();
		assertThat(ApiKeys.sameHash(hash, ApiKeys.hash(SECRET + "x"))).isFalse();
	}
}
