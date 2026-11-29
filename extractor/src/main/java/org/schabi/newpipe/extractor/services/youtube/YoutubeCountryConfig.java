package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.localization.ContentCountry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;

/**
 * Per-country language and timezone metadata plus search-isolation switches used to align YouTube
 * requests with a selected {@link ContentCountry} without changing InnerTube's English UI parsing.
 */
final class YoutubeCountryConfig {

    private static final Map<String, String> COUNTRY_TIMEZONES = Map.ofEntries(
            Map.entry("AE", "Asia/Dubai"),
            Map.entry("AR", "America/Argentina/Buenos_Aires"),
            Map.entry("AT", "Europe/Vienna"),
            Map.entry("AU", "Australia/Sydney"),
            Map.entry("AZ", "Asia/Baku"),
            Map.entry("BA", "Europe/Sarajevo"),
            Map.entry("BD", "Asia/Dhaka"),
            Map.entry("BE", "Europe/Brussels"),
            Map.entry("BG", "Europe/Sofia"),
            Map.entry("BH", "Asia/Bahrain"),
            Map.entry("BO", "America/La_Paz"),
            Map.entry("BR", "America/Sao_Paulo"),
            Map.entry("BY", "Europe/Minsk"),
            Map.entry("CA", "America/Toronto"),
            Map.entry("CH", "Europe/Zurich"),
            Map.entry("CL", "America/Santiago"),
            Map.entry("CO", "America/Bogota"),
            Map.entry("CR", "America/Costa_Rica"),
            Map.entry("CY", "Asia/Nicosia"),
            Map.entry("CZ", "Europe/Prague"),
            Map.entry("DE", "Europe/Berlin"),
            Map.entry("DK", "Europe/Copenhagen"),
            Map.entry("DO", "America/Santo_Domingo"),
            Map.entry("DZ", "Africa/Algiers"),
            Map.entry("EC", "America/Guayaquil"),
            Map.entry("EE", "Europe/Tallinn"),
            Map.entry("EG", "Africa/Cairo"),
            Map.entry("ES", "Europe/Madrid"),
            Map.entry("FI", "Europe/Helsinki"),
            Map.entry("FR", "Europe/Paris"),
            Map.entry("GB", "Europe/London"),
            Map.entry("GE", "Asia/Tbilisi"),
            Map.entry("GH", "Africa/Accra"),
            Map.entry("GR", "Europe/Athens"),
            Map.entry("GT", "America/Guatemala"),
            Map.entry("HK", "Asia/Hong_Kong"),
            Map.entry("HN", "America/Tegucigalpa"),
            Map.entry("HR", "Europe/Zagreb"),
            Map.entry("HU", "Europe/Budapest"),
            Map.entry("ID", "Asia/Jakarta"),
            Map.entry("IE", "Europe/Dublin"),
            Map.entry("IL", "Asia/Jerusalem"),
            Map.entry("IN", "Asia/Kolkata"),
            Map.entry("IQ", "Asia/Baghdad"),
            Map.entry("IS", "Atlantic/Reykjavik"),
            Map.entry("IT", "Europe/Rome"),
            Map.entry("JM", "America/Jamaica"),
            Map.entry("JO", "Asia/Amman"),
            Map.entry("JP", "Asia/Tokyo"),
            Map.entry("KE", "Africa/Nairobi"),
            Map.entry("KH", "Asia/Phnom_Penh"),
            Map.entry("KR", "Asia/Seoul"),
            Map.entry("KW", "Asia/Kuwait"),
            Map.entry("KZ", "Asia/Almaty"),
            Map.entry("LA", "Asia/Vientiane"),
            Map.entry("LB", "Asia/Beirut"),
            Map.entry("LI", "Europe/Vaduz"),
            Map.entry("LK", "Asia/Colombo"),
            Map.entry("LT", "Europe/Vilnius"),
            Map.entry("LU", "Europe/Luxembourg"),
            Map.entry("LV", "Europe/Riga"),
            Map.entry("LY", "Africa/Tripoli"),
            Map.entry("MA", "Africa/Casablanca"),
            Map.entry("ME", "Europe/Podgorica"),
            Map.entry("MK", "Europe/Skopje"),
            Map.entry("MT", "Europe/Malta"),
            Map.entry("MX", "America/Mexico_City"),
            Map.entry("MY", "Asia/Kuala_Lumpur"),
            Map.entry("NG", "Africa/Lagos"),
            Map.entry("NI", "America/Managua"),
            Map.entry("NL", "Europe/Amsterdam"),
            Map.entry("NO", "Europe/Oslo"),
            Map.entry("NP", "Asia/Kathmandu"),
            Map.entry("NZ", "Pacific/Auckland"),
            Map.entry("OM", "Asia/Muscat"),
            Map.entry("PA", "America/Panama"),
            Map.entry("PE", "America/Lima"),
            Map.entry("PG", "Pacific/Port_Moresby"),
            Map.entry("PH", "Asia/Manila"),
            Map.entry("PK", "Asia/Karachi"),
            Map.entry("PL", "Europe/Warsaw"),
            Map.entry("PR", "America/Puerto_Rico"),
            Map.entry("PT", "Europe/Lisbon"),
            Map.entry("PY", "America/Asuncion"),
            Map.entry("QA", "Asia/Qatar"),
            Map.entry("RO", "Europe/Bucharest"),
            Map.entry("RS", "Europe/Belgrade"),
            Map.entry("RU", "Europe/Moscow"),
            Map.entry("SA", "Asia/Riyadh"),
            Map.entry("SE", "Europe/Stockholm"),
            Map.entry("SG", "Asia/Singapore"),
            Map.entry("SI", "Europe/Ljubljana"),
            Map.entry("SK", "Europe/Bratislava"),
            Map.entry("SN", "Africa/Dakar"),
            Map.entry("SV", "America/El_Salvador"),
            Map.entry("TH", "Asia/Bangkok"),
            Map.entry("TN", "Africa/Tunis"),
            Map.entry("TR", "Europe/Istanbul"),
            Map.entry("TW", "Asia/Taipei"),
            Map.entry("TZ", "Africa/Dar_es_Salaam"),
            Map.entry("UA", "Europe/Kyiv"),
            Map.entry("UG", "Africa/Kampala"),
            Map.entry("US", "America/New_York"),
            Map.entry("UY", "America/Montevideo"),
            Map.entry("VE", "America/Caracas"),
            Map.entry("VN", "Asia/Ho_Chi_Minh"),
            Map.entry("YE", "Asia/Aden"),
            Map.entry("ZA", "Africa/Johannesburg"),
            Map.entry("ZW", "Africa/Harare")
    );

    private static final Map<String, String> COUNTRY_LANGUAGES = Map.ofEntries(
            Map.entry("AE", "ar"),
            Map.entry("AR", "es"),
            Map.entry("AT", "de"),
            Map.entry("AU", "en"),
            Map.entry("AZ", "az"),
            Map.entry("BA", "bs"),
            Map.entry("BD", "bn"),
            Map.entry("BE", "nl"),
            Map.entry("BG", "bg"),
            Map.entry("BH", "ar"),
            Map.entry("BO", "es"),
            Map.entry("BR", "pt"),
            Map.entry("BY", "be"),
            Map.entry("CA", "en"),
            Map.entry("CH", "de"),
            Map.entry("CL", "es"),
            Map.entry("CO", "es"),
            Map.entry("CR", "es"),
            Map.entry("CY", "el"),
            Map.entry("CZ", "cs"),
            Map.entry("DE", "de"),
            Map.entry("DK", "da"),
            Map.entry("DO", "es"),
            Map.entry("DZ", "ar"),
            Map.entry("EC", "es"),
            Map.entry("EE", "et"),
            Map.entry("EG", "ar"),
            Map.entry("ES", "es"),
            Map.entry("FI", "fi"),
            Map.entry("FR", "fr"),
            Map.entry("GB", "en"),
            Map.entry("GE", "ka"),
            Map.entry("GH", "en"),
            Map.entry("GR", "el"),
            Map.entry("GT", "es"),
            Map.entry("HK", "zh-HK"),
            Map.entry("HN", "es"),
            Map.entry("HR", "hr"),
            Map.entry("HU", "hu"),
            Map.entry("ID", "id"),
            Map.entry("IE", "en"),
            Map.entry("IL", "iw"),
            Map.entry("IN", "hi"),
            Map.entry("IQ", "ar"),
            Map.entry("IS", "is"),
            Map.entry("IT", "it"),
            Map.entry("JM", "en"),
            Map.entry("JO", "ar"),
            Map.entry("JP", "ja"),
            Map.entry("KE", "sw"),
            Map.entry("KH", "km"),
            Map.entry("KR", "ko"),
            Map.entry("KW", "ar"),
            Map.entry("KZ", "kk"),
            Map.entry("LA", "lo"),
            Map.entry("LB", "ar"),
            Map.entry("LI", "de"),
            Map.entry("LK", "si"),
            Map.entry("LT", "lt"),
            Map.entry("LU", "fr"),
            Map.entry("LV", "lv"),
            Map.entry("LY", "ar"),
            Map.entry("MA", "ar"),
            Map.entry("ME", "sr"),
            Map.entry("MK", "mk"),
            Map.entry("MT", "en"),
            Map.entry("MX", "es"),
            Map.entry("MY", "ms"),
            Map.entry("NG", "en"),
            Map.entry("NI", "es"),
            Map.entry("NL", "nl"),
            Map.entry("NO", "no"),
            Map.entry("NP", "ne"),
            Map.entry("NZ", "en"),
            Map.entry("OM", "ar"),
            Map.entry("PA", "es"),
            Map.entry("PE", "es"),
            Map.entry("PG", "en"),
            Map.entry("PH", "fil"),
            Map.entry("PK", "ur"),
            Map.entry("PL", "pl"),
            Map.entry("PR", "es"),
            Map.entry("PT", "pt"),
            Map.entry("PY", "es"),
            Map.entry("QA", "ar"),
            Map.entry("RO", "ro"),
            Map.entry("RS", "sr"),
            Map.entry("RU", "ru"),
            Map.entry("SA", "ar"),
            Map.entry("SE", "sv"),
            Map.entry("SG", "en"),
            Map.entry("SI", "sl"),
            Map.entry("SK", "sk"),
            Map.entry("SN", "fr"),
            Map.entry("SV", "es"),
            Map.entry("TH", "th"),
            Map.entry("TN", "ar"),
            Map.entry("TR", "tr"),
            Map.entry("TW", "zh-TW"),
            Map.entry("TZ", "sw"),
            Map.entry("UA", "uk"),
            Map.entry("UG", "en"),
            Map.entry("US", "en"),
            Map.entry("UY", "es"),
            Map.entry("VE", "es"),
            Map.entry("VN", "vi"),
            Map.entry("YE", "ar"),
            Map.entry("ZA", "en"),
            Map.entry("ZW", "en")
    );

    private static volatile boolean matchLanguageToCountry = false;
    private static volatile boolean anonymousCountrySearch = false;

    private YoutubeCountryConfig() {
    }

    static boolean isMatchLanguageToCountry() {
        return matchLanguageToCountry;
    }

    static void setMatchLanguageToCountry(final boolean enabled) {
        matchLanguageToCountry = enabled;
    }

    static boolean isAnonymousCountrySearch() {
        return anonymousCountrySearch;
    }

    static void setAnonymousCountrySearch(final boolean enabled) {
        anonymousCountrySearch = enabled;
    }

    static int getUtcOffsetMinutes(@Nullable final ContentCountry contentCountry) {
        if (contentCountry == null) {
            return 0;
        }
        return getUtcOffsetMinutes(contentCountry.getCountryCode());
    }

    static int getUtcOffsetMinutes(@Nullable final String countryCode) {
        if (!matchLanguageToCountry || countryCode == null || countryCode.isEmpty()) {
            return 0;
        }
        final String zoneId = COUNTRY_TIMEZONES.get(countryCode.toUpperCase(Locale.ROOT));
        if (zoneId == null) {
            return 0;
        }
        try {
            return ZoneId.of(zoneId).getRules().getOffset(Instant.now()).getTotalSeconds() / 60;
        } catch (final Exception ignored) {
            return 0;
        }
    }

    @Nonnull
    static String getLanguageCode(@Nullable final ContentCountry contentCountry) {
        if (contentCountry == null) {
            return "en";
        }
        return getLanguageCode(contentCountry.getCountryCode());
    }

    @Nonnull
    static String getLanguageCode(@Nullable final String countryCode) {
        if (countryCode == null || countryCode.isEmpty()) {
            return "en";
        }
        return COUNTRY_LANGUAGES.getOrDefault(countryCode.toUpperCase(Locale.ROOT), "en");
    }
}
