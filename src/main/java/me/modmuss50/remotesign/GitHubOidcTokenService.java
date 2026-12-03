package me.modmuss50.remotesign;

import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import java.io.IOException;
import java.net.http.HttpClient;

public abstract class GitHubOidcTokenService implements BuildService<BuildServiceParameters.None> {
	static final String NAME = "remoteSignGitHubOidcToken";

	private String token;

	synchronized String getToken(HttpClient client) throws IOException, InterruptedException {
		if (token == null) {
			token = GitHubActionsOidc.fetchToken(client);
		}

		return token;
	}
}
