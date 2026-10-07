package org.schabi.newpipe.extractor.services.youtube;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getUrlFromNavigationEndpoint;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.channel.ChannelAbout;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.Utils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds and reads the "About" of a channel, which is what the page of the channel opens in a panel
 * when its description is tapped: the page has the token to ask for it in its header, and the
 * answer has the details of the channel.
 */
public final class YoutubeChannelAboutHelper {

    /** A date with the month in words, "Feb 19, 2012" or "19 Feb 2012". */
    private static final Pattern MONTH_FIRST = Pattern.compile(
            "(\\p{L}+)\\.?\\s+(\\d{1,2}),?\\s+(\\d{4})");
    private static final Pattern DAY_FIRST = Pattern.compile(
            "(\\d{1,2})\\.?\\s+(?:de\\s+)?(\\p{L}+)\\.?,?\\s+(?:de\\s+)?(\\d{4})");
    /** A date of the numbers of the year, the month and the day, in this order, as in Japanese. */
    private static final Pattern YEAR_FIRST = Pattern.compile(
            "(\\d{4})\\D{1,3}(\\d{1,2})\\D{1,3}(\\d{1,2})");

    private YoutubeChannelAboutHelper() {
    }

    /**
     * @param header the header of the page of a channel, which is the {@code pageHeaderRenderer}
     * @return the token to ask for the About, which is in the action of the description
     */
    @Nonnull
    public static Optional<String> findAboutToken(@Nonnull final JsonObject header) {
        return findToken(header);
    }

    @Nonnull
    private static Optional<String> findToken(@Nullable final Object node) {
        if (node instanceof JsonArray) {
            for (final Object child : (JsonArray) node) {
                final Optional<String> token = findToken(child);
                if (token.isPresent()) {
                    return token;
                }
            }
        } else if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            if (object.has("showEngagementPanelEndpoint")) {
                final Optional<String> token = findContinuationToken(
                        object.getObject("showEngagementPanelEndpoint"));
                if (token.isPresent()) {
                    return token;
                }
            }
            for (final Object child : object.values()) {
                final Optional<String> token = findToken(child);
                if (token.isPresent()) {
                    return token;
                }
            }
        }
        return Optional.empty();
    }

    @Nonnull
    private static Optional<String> findContinuationToken(@Nullable final Object node) {
        if (node instanceof JsonArray) {
            for (final Object child : (JsonArray) node) {
                final Optional<String> token = findContinuationToken(child);
                if (token.isPresent()) {
                    return token;
                }
            }
        } else if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            final String token = object.getObject("continuationCommand").getString("token");
            if (!isNullOrEmpty(token)) {
                return Optional.of(token);
            }
            for (final Object child : object.values()) {
                final Optional<String> found = findContinuationToken(child);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * @param response the answer to the token of the About
     * @param locale   the language of the answer, to read the date of the creation of the channel
     * @return what the answer tells
     * @throws ParsingException if the answer has no About
     */
    @Nonnull
    public static ChannelAbout parse(@Nonnull final JsonObject response,
                                     @Nonnull final Locale locale) throws ParsingException {
        final JsonObject about = response.getArray("onResponseReceivedEndpoints")
                .streamAsJsonObjects()
                .map(endpoint -> endpoint.getObject("appendContinuationItemsAction"))
                .flatMap(action -> action.getArray("continuationItems").streamAsJsonObjects())
                .map(item -> item.getObject("aboutChannelRenderer").getObject("metadata")
                        .getObject("aboutChannelViewModel"))
                .filter(model -> !model.isEmpty())
                .findFirst()
                .orElseThrow(() -> new ParsingException("The answer has no About of a channel"));

        final String joinedDateText = emptyToNull(about.getObject("joinedDateText")
                .getString("content"));

        return new ChannelAbout(
                emptyToNull(about.getString("description")),
                emptyToNull(about.getString("country")),
                joinedDateText,
                joinedDateText == null ? null : parseDate(joinedDateText, locale),
                subscriberCount(about.getString("subscriberCountText")),
                exactCount(about.getString("viewCountText")),
                exactCount(about.getString("videoCountText")),
                links(about.getArray("links")));
    }

    @Nullable
    private static String emptyToNull(@Nullable final String text) {
        return isNullOrEmpty(text) ? null : text;
    }

    private static long subscriberCount(@Nullable final String text) {
        if (isNullOrEmpty(text)) {
            return ChannelAbout.UNKNOWN_COUNT;
        }
        try {
            return Utils.mixedNumberWordToLong(text);
        } catch (final NumberFormatException | ParsingException e) {
            return ChannelAbout.UNKNOWN_COUNT;
        }
    }

    /** The count of the About is written in full, as "141,886,619,308 views". */
    private static long exactCount(@Nullable final String text) {
        if (isNullOrEmpty(text)) {
            return ChannelAbout.UNKNOWN_COUNT;
        }
        final String digits = Utils.removeNonDigitCharacters(text);
        if (digits.isEmpty() || digits.length() > 18) {
            return ChannelAbout.UNKNOWN_COUNT;
        }
        return Long.parseLong(digits);
    }

    @Nonnull
    private static List<ChannelAbout.Link> links(@Nonnull final JsonArray links) {
        final List<ChannelAbout.Link> result = new ArrayList<>();
        links.streamAsJsonObjects()
                .map(link -> link.getObject("channelExternalLinkViewModel"))
                .forEachOrdered(link -> {
                    final String title = link.getObject("title").getString("content");
                    final String url = link.getObject("link").getArray("commandRuns")
                            .streamAsJsonObjects()
                            .map(run -> getUrlFromNavigationEndpoint(
                                    run.getObject("onTap").getObject("innertubeCommand")))
                            .filter(address -> !isNullOrEmpty(address))
                            .findFirst()
                            .orElse(null);
                    if (url != null) {
                        result.add(new ChannelAbout.Link(isNullOrEmpty(title)
                                ? link.getObject("link").getString("content", url) : title, url));
                    }
                });
        return List.copyOf(result);
    }

    /**
     * Reads the day out of the text which says when the channel was created, such as
     * "Joined Feb 19, 2012" or "Beigetreten am 19. Feb. 2012".
     *
     * <p>
     * The text is in the language of the extractor and the service words it as it pleases, so
     * only the dates which have the month in words and the year with four digits are read, and
     * {@code null} is returned for any other.
     * </p>
     *
     * @param text   the text
     * @param locale the language of the text
     * @return the day, or {@code null} if it can't be read
     */
    @Nullable
    public static LocalDate parseDate(@Nonnull final String text, @Nonnull final Locale locale) {
        Matcher matcher = MONTH_FIRST.matcher(text);
        while (matcher.find()) {
            final LocalDate date = toDate(matcher.group(1), matcher.group(2), matcher.group(3),
                    locale);
            if (date != null) {
                return date;
            }
        }

        matcher = DAY_FIRST.matcher(text);
        while (matcher.find()) {
            final LocalDate date = toDate(matcher.group(2), matcher.group(1), matcher.group(3),
                    locale);
            if (date != null) {
                return date;
            }
        }

        matcher = YEAR_FIRST.matcher(text);
        if (matcher.find()) {
            try {
                return LocalDate.of(Integer.parseInt(matcher.group(1)),
                        Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
            } catch (final DateTimeException e) {
                // Not a date
            }
        }
        return null;
    }

    @Nullable
    private static LocalDate toDate(final String month, final String day, final String year,
                                    final Locale locale) {
        // The formatter wants the month as the language writes it, which has a capital letter in
        // some languages and not in others, and it is not known which here
        final String capitalized = month.substring(0, 1).toUpperCase(locale)
                + month.substring(1).toLowerCase(locale);
        // Some languages write the short month with a period, such as "Feb." in German
        for (final String name : new String[] {month, capitalized, month.toLowerCase(locale)}) {
            for (final String written : new String[] {name, name + "."}) {
                for (final String pattern : new String[] {"MMM d uuuu", "MMMM d uuuu",
                        "LLL d uuuu", "LLLL d uuuu"}) {
                    try {
                        // Strictly, so that a day which the month has not is not moved to one
                        // which it has
                        return LocalDate.parse(written + " " + day + " " + year,
                                DateTimeFormatter.ofPattern(pattern, locale)
                                        .withResolverStyle(ResolverStyle.STRICT));
                    } catch (final DateTimeParseException ignored) {
                        // Try the next form of the month
                    }
                }
            }
        }
        return null;
    }
}
