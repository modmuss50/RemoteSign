package me.modmuss50.remotesign;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;

public class RemoteSignatureProvider implements SignatureProvider {
	private static final int MAX_RETRIES = 5;

	private final SignatureMethod signatureMethod;
	private final String serverUrl;
	private final String authKey;
	private final boolean useGitHubOidc;

	public RemoteSignatureProvider(SignatureMethod signatureMethod, String serverUrl, String authKey) {
		this(signatureMethod, serverUrl, authKey, true);
	}

	RemoteSignatureProvider(SignatureMethod signatureMethod, String serverUrl, String authKey, boolean useGitHubOidc) {
		this.signatureMethod = Objects.requireNonNull(signatureMethod);
		this.serverUrl = Objects.requireNonNull(serverUrl);
		this.authKey = Objects.requireNonNull(authKey);
		this.useGitHubOidc = useGitHubOidc;
	}

	@Override
	public void sign(File file, OutputStream outputStream) throws IOException {
		sign(file, outputStream, null);
	}

	void sign(File file, OutputStream outputStream, GitHubOidcTokenService tokenService) throws IOException {
		IOException exception = null;
		// Keep both bearer credentials scoped to their original endpoints.
		HttpClient.Builder clientBuilder = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NEVER);

		try (HttpClient httpClient = clientBuilder.build()) {
			String oidcToken = null;
			if (useGitHubOidc) {
				oidcToken = tokenService == null ? GitHubActionsOidc.fetchToken(httpClient) : tokenService.getToken(httpClient);
			}

			for (int i = 0; i < MAX_RETRIES; i++) {
				byte[] bytes;

				try {
					bytes = signFile(httpClient, file, oidcToken);
				} catch (IOException e) {
					if (exception == null) {
						exception = new IOException("Failed to sign: " + file);
					}

					exception.addSuppressed(e);
					continue;
				}

				outputStream.write(bytes);
				return;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while signing: " + file, e);
		}

		throw exception;
	}

	private byte[] signFile(HttpClient httpClient, File file, String oidcToken) throws IOException, InterruptedException {
		MultipartBodyBuilder body = new MultipartBodyBuilder()
				.addText("op", signatureMethod.name())
				.addText("key", authKey)
				.addFile("file", file.toPath());
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(serverUrl))
				.header("Content-Type", body.contentType())
				.POST(body.build());
		if (oidcToken != null) {
			request.header("Authorization", "Bearer " + oidcToken);
		}

		HttpResponse<byte[]> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
		if (response.statusCode() != 200) {
			throw new IOException("Failed to post, return code: " + response.statusCode());
		}

		byte[] bytes = response.body();
		if (bytes.length == 0) {
			throw new IOException("No data copied");
		}

		return bytes;
	}
}
