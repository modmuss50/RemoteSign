package me.modmuss50.remotesign;

import groovy.json.JsonException;
import groovy.json.JsonSlurper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

final class GitHubActionsOidc {
	private static final String AUDIENCE = "signd";

	private GitHubActionsOidc() {
	}

	private static HttpRequest createTokenRequest() throws IOException {
		String endpoint = System.getenv("ACTIONS_ID_TOKEN_REQUEST_URL");
		String credential = System.getenv("ACTIONS_ID_TOKEN_REQUEST_TOKEN");

		if (endpoint == null || endpoint.isBlank() || credential == null || credential.isBlank()) {
			throw new IOException("GitHub Actions OIDC requires both ACTIONS_ID_TOKEN_REQUEST_URL and ACTIONS_ID_TOKEN_REQUEST_TOKEN");
		}

		URI uri = URI.create(endpoint);
		String separator = uri.getRawQuery() == null ? "?" : "&";

		return HttpRequest.newBuilder(URI.create(endpoint + separator + "audience=" + AUDIENCE))
				.timeout(Duration.ofSeconds(30))
				.header("Authorization", "Bearer " + credential)
				.header("Accept", "application/json")
				.GET()
				.build();
	}

	static String fetchToken(HttpClient client) throws IOException, InterruptedException {
		HttpResponse<String> response = client.send(createTokenRequest(), HttpResponse.BodyHandlers.ofString());

		if (response.statusCode() != 200) {
			throw new IOException("GitHub Actions OIDC token request returned HTTP " + response.statusCode());
		}

		Object body;

		try {
			body = new JsonSlurper().parseText(response.body());
		} catch (JsonException | IllegalArgumentException e) {
			// Parser errors can include snippets of the response.
			throw new IOException("GitHub Actions OIDC response was not valid JSON");
		}

		if (body instanceof Map<?, ?> fields && fields.get("value") instanceof String token && !token.isBlank()) {
			return token;
		}

		throw new IOException("GitHub Actions OIDC response did not contain a non-blank token");
	}
}
