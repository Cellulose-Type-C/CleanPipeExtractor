package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Tells what the YouTube extraction is doing, in short lines of text, so that an application can
 * log it and a failure can be understood: which client was asked, what it answered, what took how
 * long. Nothing is ever said about the account of the user: no cookie, token or identifier, only
 * the names of clients, the status and reason of the answers and counts.
 *
 * <p>
 * Nothing is done, and nothing is built, unless the application sets a listener.
 * </p>
 */
public final class YoutubeDiagnostics {

    @Nullable
    private static volatile Consumer<String> listener;

    private YoutubeDiagnostics() {
    }

    static void setListener(@Nullable final Consumer<String> newListener) {
        listener = newListener;
    }

    /**
     * Says something, which is for the extractor and not for applications.
     *
     * @param message builds the line, which is only done if someone is listening
     */
    public static void log(@Nonnull final Supplier<String> message) {
        final Consumer<String> current = listener;
        if (current == null) {
            return;
        }
        try {
            current.accept(message.get());
        } catch (final RuntimeException ignored) {
            // Diagnostics must never break an extraction
        }
    }
}
