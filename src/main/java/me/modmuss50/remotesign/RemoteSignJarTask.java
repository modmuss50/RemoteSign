package me.modmuss50.remotesign;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.services.ServiceReference;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

import javax.inject.Inject;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;

@DisableCachingByDefault(because = "The remote signing service can produce different signatures for the same input")
public abstract class RemoteSignJarTask extends DefaultTask {
	@InputFile
	@PathSensitive(PathSensitivity.ABSOLUTE)
	abstract RegularFileProperty getInput();

	@Input
	abstract Property<SignatureMethod> getSignatureMethod();

	@Input
	protected abstract Property<SignatureProvider> getSignatureProvider();

	@ServiceReference(GitHubOidcTokenService.NAME)
	protected abstract Property<GitHubOidcTokenService> getOidcTokenService();

	@OutputFile
	abstract RegularFileProperty getOutput();

	@Inject
	protected abstract WorkerExecutor getWorkerExecutor();

	public RemoteSignJarTask() {
		getInput().finalizeValueOnRead();
		getOutput().finalizeValueOnRead();
		getSignatureMethod().finalizeValueOnRead();
		getSignatureProvider().set(getSignatureMethod().map(signatureMethod -> {
            final RemoteSignExtension extension = getProject().getExtensions().getByType(RemoteSignExtension.class);
            return extension.signatureProvider(signatureMethod);
        }));
	}

	@TaskAction
	public void doTask() {
		final WorkQueue workQueue = getWorkerExecutor().noIsolation();

		workQueue.submit(SignWorkAction.class, parameters -> {
			parameters.getInputFile().set(getInput());
			parameters.getOutputFile().set(getOutput());
			parameters.getSignatureProvider().set(getSignatureProvider().get());
			parameters.getOidcTokenService().set(getOidcTokenService());
		});
	}

	public interface SignWorkParameters extends WorkParameters {
		RegularFileProperty getInputFile();
		RegularFileProperty getOutputFile();

		Property<SignatureProvider> getSignatureProvider();
		Property<GitHubOidcTokenService> getOidcTokenService();
	}

	public abstract static class SignWorkAction implements WorkAction<SignWorkParameters> {
		@Override
		public void execute() {
			final File input = getParameters().getInputFile().getAsFile().get();
			final File output = getParameters().getOutputFile().get().getAsFile();

			if (!input.exists() || input.length() == 0) {
				throw new UncheckedIOException(new FileNotFoundException(input.getAbsolutePath() + " does not exist or is empty"));
			}

			try (OutputStream outputStream = Files.newOutputStream(output.toPath())) {
				SignatureProvider provider = getParameters().getSignatureProvider().get();
				if (provider instanceof RemoteSignatureProvider remoteProvider) {
					remoteProvider.sign(input, outputStream, getParameters().getOidcTokenService().get());
				} else {
					provider.sign(input, outputStream);
				}
			} catch (IOException e) {
				throw new UncheckedIOException("Failed to sign jar: " + e.getMessage(), e);
			}
		}
	}
}
