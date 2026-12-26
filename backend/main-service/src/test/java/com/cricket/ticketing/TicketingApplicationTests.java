package com.cricket.ticketing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TicketingApplicationTests extends IntegrationTest {

	@Test
	void contextLoads() {
	}

	/** springdoc builds the OpenAPI spec from the controllers; Swagger UI at /swagger-ui.html reads it. */
	@Test
	void openApiSpecListsOurEndpoints() {
		assertThat(mvc.get().uri("/v3/api-docs"))
				.hasStatusOk()
				.bodyJson()
				.hasPathSatisfying("$.paths['/api/v1/matches']", v -> v.assertThat().isNotNull())
				.hasPathSatisfying("$.paths['/api/v1/admin/stadiums/{stadiumId}/layout']", v -> v.assertThat().isNotNull());
	}

}
