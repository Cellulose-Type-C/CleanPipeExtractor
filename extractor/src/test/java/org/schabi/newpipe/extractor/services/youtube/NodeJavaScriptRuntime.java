package org.schabi.newpipe.extractor.services.youtube;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs the programs with Node.js, in a new context which has the language and nothing else, as
 * the application's runtime does. Tests which use it are skipped where Node.js is not installed.
 */
final class NodeJavaScriptRuntime implements YoutubeJavaScriptRuntime {

    private static final String RUNNER = "const vm=require('vm'),fs=require('fs');"
            + "process.stdout.write(vm.runInNewContext(fs.readFileSync(process.argv[1],'utf8')));";

    static boolean isAvailable() {
        try {
            final Process process = new ProcessBuilder("node", "--version").start();
            return process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (final IOException | InterruptedException e) {
            return false;
        }
    }

    @Override
    public String evaluate(final String program) {
        try {
            final Path file = Files.createTempFile("youtube-program", ".js");
            try {
                Files.writeString(file, program, StandardCharsets.UTF_8);
                final Process process = new ProcessBuilder(List.of("node", "-e", RUNNER,
                        file.toString()))// Node prints the source of the program with its errors, which is far too much
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                final byte[] output = process.getInputStream().readAllBytes();
                if (!process.waitFor(300, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IllegalStateException("node failed, exit code " + process.exitValue());
                }
                return new String(output, StandardCharsets.UTF_8);
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (final IOException e) {
            throw new IllegalStateException(e);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
