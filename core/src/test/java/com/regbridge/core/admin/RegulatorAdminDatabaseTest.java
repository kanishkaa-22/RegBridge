package com.regbridge.core.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.regbridge.core.common.web.InvalidInputException;
import com.regbridge.core.testsupport.WithPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** POST /api/admin/regulators on the seeded test container (synthetic: regbridge.data_kind not set). ROLLED BACK. */
@SpringBootTest
@WithPostgres
@Transactional
class RegulatorAdminDatabaseTest {

	@Autowired
	private RegulatorAdminService service;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void anAdminCreatesARegulatorOfTheDatabasesKindAndTheAuditLogNamesThem() {
		UUID admin = jdbc.queryForObject("select id from app_user where email = 'seed-bot@regbridge.local'", UUID.class);

		RegulatorAdminService.RegulatorItem created = service.create(admin,
				new RegulatorAdminService.CreateRegulator(" syn-reg2 ", " [FICTITIOUS] Second Regulator ",
						"https://regulator2.example.invalid"));

		assertThat(created.code()).isEqualTo("SYN-REG2");
		assertThat(created.name()).isEqualTo("[FICTITIOUS] Second Regulator");
		assertThat(created.jurisdiction()).isEqualTo("IN");
		assertThat(created.synthetic()).isTrue();
		assertThat(jdbc.queryForObject("select is_synthetic from regulator where id = ?", Boolean.class, created.id())).isTrue();
		assertThat(jdbc.queryForObject("""
				select actor_id from audit_log where table_name = 'regulator' and action = 'INSERT'
				  and row_pk = jsonb_build_object('id', ?::text)""", UUID.class, created.id().toString())).isEqualTo(admin);

		assertThatThrownBy(() -> service.create(admin, new RegulatorAdminService.CreateRegulator("Syn-Reg2", "Again", null)))
				.isInstanceOf(RegulatorAdminService.RegulatorAlreadyExistsException.class)
				.hasMessageContaining(created.id().toString());
	}

	@Test
	void codeNameAndWebsiteAreChecked() {
		for (String code : List.of("IRDAI", "SYN-IRA", "pfrda", "A1")) {
			assertThat(RegulatorAdminService.validCode(code)).as(code).isEqualTo(code.toUpperCase());
		}
		for (String code : List.of("I", "1RDAI", "-IRDAI", "IRD AI", "IRDAI_X", "A".repeat(21), "")) {
			assertThatThrownBy(() -> RegulatorAdminService.validCode(code)).as(code)
					.isInstanceOf(InvalidInputException.class);
		}
		UUID admin = UUID.randomUUID();
		assertThatThrownBy(() -> service.create(admin, null)).isInstanceOf(InvalidInputException.class);
		assertThatThrownBy(() -> service.create(admin, new RegulatorAdminService.CreateRegulator("SYN-X", " ", null)))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("'name'");
		assertThatThrownBy(() -> service.create(admin,
				new RegulatorAdminService.CreateRegulator("SYN-X", "X", "ftp://x.invalid")))
				.isInstanceOf(InvalidInputException.class).hasMessageContaining("'website'");
	}
}
