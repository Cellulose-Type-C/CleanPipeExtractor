package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;

/**
 * Runs JavaScript, which the extractor needs to read what YouTube hides in its player: the
 * addresses of the streams of some clients are scrambled by functions which are only in the
 * JavaScript player of the website, and which change all the time.
 *
 * <p>
 * The extractor does not bring an engine, which is something for the application to choose. It
 * must be a recent one: the program which finds the functions in the player is written in modern
 * JavaScript (ES2022), so an old interpreter such as Rhino can not run it. QuickJS (a recent
 * version) is a good choice, as it is small and works on Android. The program takes from a few to
 * tens of seconds the first time for a new version of the player, depending on the speed of the
 * device, and needs a few hundred megabytes of memory, so an engine with a limit should have at
 * least 512 MB. Later runs are about ten times faster.
 * </p>
 *
 * <p>
 * It is called from the thread which extracts, which waits for it. Implementations are called
 * from any thread, one program at a time per extraction, and must not share anything between
 * calls.
 * </p>
 *
 * @see YoutubeService#setJavaScriptRuntime(YoutubeJavaScriptRuntime)
 */
@FunctionalInterface
public interface YoutubeJavaScriptRuntime {

    /**
     * Runs a program in a new, empty JavaScript environment, which has the language and nothing
     * else: no browser or Node.js objects.
     *
     * @param program the source of a script
     * @return the value which its last statement evaluates to, which is a string
     * @throws RuntimeException if the program fails to run or does not end with a string
     */
    @Nonnull
    String evaluate(@Nonnull String program);
}
