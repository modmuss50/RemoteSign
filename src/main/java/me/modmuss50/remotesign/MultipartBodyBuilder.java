package me.modmuss50.remotesign;

import java.io.FileNotFoundException;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class MultipartBodyBuilder {
	private final String boundary = UUID.randomUUID().toString();
	private final List<BodyPublisher> parts = new ArrayList<>();

	MultipartBodyBuilder addText(String name, String value) {
		parts.add(BodyPublishers.ofString(partHeader(name)
				+ "\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n" + value + "\r\n"));
		return this;
	}

	MultipartBodyBuilder addFile(String name, Path file) throws FileNotFoundException {
		BodyPublisher contents = BodyPublishers.ofFile(file);
		String filename = escapeParameter(file.getFileName().toString());
		parts.add(BodyPublishers.ofString(partHeader(name) + "; filename=\"" + filename
				+ "\"\r\nContent-Type: application/octet-stream\r\n\r\n"));
		parts.add(contents);
		parts.add(BodyPublishers.ofString("\r\n"));
		return this;
	}

	String contentType() {
		return "multipart/form-data; boundary=" + boundary;
	}

	BodyPublisher build() {
		List<BodyPublisher> body = new ArrayList<>(parts);
		body.add(BodyPublishers.ofString("--" + boundary + "--\r\n"));
		return BodyPublishers.concat(body.toArray(BodyPublisher[]::new));
	}

	private String partHeader(String name) {
		return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + escapeParameter(name) + "\"";
	}

	private static String escapeParameter(String value) {
		return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "%0D").replace("\n", "%0A");
	}
}
