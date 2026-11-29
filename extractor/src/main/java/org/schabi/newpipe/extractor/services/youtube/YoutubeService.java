package org.schabi.newpipe.extractor.services.youtube;

import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.AUDIO;
import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.COMMENTS;
import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.LIVE;
import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.VIDEO;

import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.channel.ChannelExtractor;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor;
import org.schabi.newpipe.extractor.comments.CommentsExtractor;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.NotSignedInException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.feed.FeedExtractor;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.kiosk.KioskList;
import org.schabi.newpipe.extractor.linkhandler.LinkHandler;
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.linkhandler.ReadyChannelTabListLinkHandler;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeBrowseChannelsExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelSearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelTabExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeCommentsExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeFeedExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMixPlaylistExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMusicSearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubePlaylistExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSubscriptionExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSuggestionExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeHypeExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeShortsFeedExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeTopicExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeLiveExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeTrendingGamingVideosExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeTrendingMoviesAndShowsTrailersExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeTrendingMusicExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeTrendingPodcastsEpisodesExtractor;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeCommentsLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeExploreLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeLiveLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubePlaylistLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeTrendingGamingVideosLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeTrendingMoviesAndShowsTrailersLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeTrendingMusicLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeTrendingPodcastsEpisodesLinkHandlerFactory;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor;
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor;

import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/*
 * Created by Christian Schabesberger on 23.08.15.
 *
 * Copyright (C) 2018 Christian Schabesberger <chris.schabesberger@mailbox.org>
 * YoutubeService.java is part of CleanPipe Extractor.
 *
 * CleanPipe Extractor is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * CleanPipe Extractor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with CleanPipe Extractor.  If not, see <http://www.gnu.org/licenses/>.
 */

public class YoutubeService extends StreamingService {

    public YoutubeService(final int id) {
        super(id, "YouTube", EnumSet.of(AUDIO, VIDEO, LIVE, COMMENTS));
    }

    @Override
    public String getBaseUrl() {
        return "https://youtube.com";
    }

    @Override
    public LinkHandlerFactory getStreamLHFactory() {
        return YoutubeStreamLinkHandlerFactory.getInstance();
    }

    @Override
    public ListLinkHandlerFactory getChannelLHFactory() {
        return YoutubeChannelLinkHandlerFactory.getInstance();
    }

    @Override
    public ListLinkHandlerFactory getChannelTabLHFactory() {
        return YoutubeChannelTabLinkHandlerFactory.getInstance();
    }

    @Override
    public ListLinkHandlerFactory getPlaylistLHFactory() {
        return YoutubePlaylistLinkHandlerFactory.getInstance();
    }

    @Override
    public SearchQueryHandlerFactory getSearchQHFactory() {
        return YoutubeSearchQueryHandlerFactory.getInstance();
    }

    @Override
    public StreamExtractor getStreamExtractor(final LinkHandler linkHandler) {
        return new YoutubeStreamExtractor(this, linkHandler);
    }

    @Override
    public ChannelExtractor getChannelExtractor(final ListLinkHandler linkHandler) {
        return new YoutubeChannelExtractor(this, linkHandler);
    }

    @Override
    public ChannelTabExtractor getChannelTabExtractor(final ListLinkHandler linkHandler) {
        if (linkHandler instanceof ReadyChannelTabListLinkHandler) {
            return ((ReadyChannelTabListLinkHandler) linkHandler).getChannelTabExtractor(this);
        } else if (!linkHandler.getContentFilters().isEmpty()
                && YoutubeChannelTabLinkHandlerFactory.SEARCH_TAB.equals(
                        linkHandler.getContentFilters().get(0))) {
            return new YoutubeChannelSearchExtractor(this, linkHandler);
        } else {
            return new YoutubeChannelTabExtractor(this, linkHandler);
        }
    }

    @Override
    public PlaylistExtractor getPlaylistExtractor(final ListLinkHandler linkHandler) {
        if (YoutubeParsingHelper.isYoutubeMixId(linkHandler.getId())) {
            return new YoutubeMixPlaylistExtractor(this, linkHandler);
        } else {
            return new YoutubePlaylistExtractor(this, linkHandler);
        }
    }

    @Override
    public SearchExtractor getSearchExtractor(final SearchQueryHandler query) {
        final List<String> contentFilters = query.getContentFilters();

        if (!contentFilters.isEmpty() && contentFilters.get(0).startsWith("music_")) {
            return new YoutubeMusicSearchExtractor(this, query);
        } else {
            return new YoutubeSearchExtractor(this, query);
        }
    }

    @Override
    public SuggestionExtractor getSuggestionExtractor() {
        return new YoutubeSuggestionExtractor(this);
    }

    /**
     * The channels which YouTube suggests to browse, by category, for the Explore page. They are
     * not a kiosk because the kiosks list videos.
     *
     * @return the extractor of the suggested channels
     * @throws ParsingException if its link handler can't be made
     */
    @Nonnull
    public YoutubeBrowseChannelsExtractor getBrowseChannelsExtractor() throws ParsingException {
        final YoutubeExploreLinkHandlerFactory linkHandlerFactory =
                YoutubeExploreLinkHandlerFactory.CHANNELS;
        return new YoutubeBrowseChannelsExtractor(
                this, linkHandlerFactory.fromId(linkHandlerFactory.getKioskId()));
    }

    /** Builds the extractor of a list of the Explore page. */
    private interface ExploreKioskFactory {
        KioskExtractor<?> create(String kioskId, ListLinkHandler linkHandler);
    }

    private static void addExploreKiosk(final KioskList list,
                                        final YoutubeExploreLinkHandlerFactory linkHandlerFactory,
                                        final ExploreKioskFactory factory) throws Exception {
        list.addKioskEntry(
                (streamingService, url, id) ->
                        factory.create(id, linkHandlerFactory.fromUrl(url)),
                linkHandlerFactory,
                linkHandlerFactory.getKioskId());
    }

    @Override
    public KioskList getKioskList() throws ExtractionException {
        final KioskList list = new KioskList(this);
        final ListLinkHandlerFactory runningLivesLHF =
                YoutubeLiveLinkHandlerFactory.INSTANCE;
        final ListLinkHandlerFactory trendingPodcastsEpisodesLHF =
                YoutubeTrendingPodcastsEpisodesLinkHandlerFactory.INSTANCE;
        final ListLinkHandlerFactory trendingGamingVideosLHF =
                YoutubeTrendingGamingVideosLinkHandlerFactory.INSTANCE;
        final ListLinkHandlerFactory trendingMoviesAndShowsLHF =
                YoutubeTrendingMoviesAndShowsTrailersLinkHandlerFactory.INSTANCE;
        final ListLinkHandlerFactory trendingMusicLHF =
                YoutubeTrendingMusicLinkHandlerFactory.INSTANCE;

        try {
            list.addKioskEntry(
                    (streamingService, url, id) -> new YoutubeLiveExtractor(
                            YoutubeService.this,
                            runningLivesLHF.fromUrl(url),
                            id),
                    runningLivesLHF,
                    YoutubeLiveLinkHandlerFactory.KIOSK_ID
            );
            list.addKioskEntry(
                    (streamingService, url, id) -> new YoutubeTrendingPodcastsEpisodesExtractor(
                            YoutubeService.this,
                            trendingPodcastsEpisodesLHF.fromUrl(url),
                            id),
                    trendingPodcastsEpisodesLHF,
                    YoutubeTrendingPodcastsEpisodesLinkHandlerFactory.KIOSK_ID
            );
            list.addKioskEntry(
                    (streamingService, url, id) -> new YoutubeTrendingGamingVideosExtractor(
                            YoutubeService.this,
                            trendingGamingVideosLHF.fromUrl(url),
                            id),
                    trendingGamingVideosLHF,
                    YoutubeTrendingGamingVideosLinkHandlerFactory.KIOSK_ID
            );
            list.addKioskEntry(
                    (streamingService, url, id) ->
                            new YoutubeTrendingMoviesAndShowsTrailersExtractor(
                                    YoutubeService.this,
                                    trendingMoviesAndShowsLHF.fromUrl(url),
                                    id),
                    trendingMoviesAndShowsLHF,
                    YoutubeTrendingMoviesAndShowsTrailersLinkHandlerFactory.KIOSK_ID
            );
            list.addKioskEntry(
                    (streamingService, url, id) -> new YoutubeTrendingMusicExtractor(
                            YoutubeService.this,
                            trendingMusicLHF.fromUrl(url),
                            id),
                    trendingMusicLHF,
                    YoutubeTrendingMusicLinkHandlerFactory.KIOSK_ID
            );
            // The combined Trending list was removed from the interface of YouTube on July 21,
            // 2025, and answers with an error since, so it is not offered. Hype is the closest
            // there is, and the topics and the Shorts are what the Explore page of YouTube has
            // which needs no account
            addExploreKiosk(list, YoutubeExploreLinkHandlerFactory.HYPE,
                    (id, lh) -> new YoutubeHypeExtractor(this, lh, id));
            addExploreKiosk(list, YoutubeExploreLinkHandlerFactory.NEWS,
                    (id, lh) -> new YoutubeTopicExtractor(
                            this, lh, id, "UCYfdidRxbB8Qhf0Nx7ioOYw"));
            addExploreKiosk(list, YoutubeExploreLinkHandlerFactory.SPORTS,
                    (id, lh) -> new YoutubeTopicExtractor(
                            this, lh, id, "UCEgdi0XIXXZ-qJOFPf4JSKw"));
            addExploreKiosk(list, YoutubeExploreLinkHandlerFactory.FASHION_AND_BEAUTY,
                    (id, lh) -> new YoutubeTopicExtractor(
                            this, lh, id, "UCrpQ4p1Ql_hG8rKXIKM1MOQ"));
            addExploreKiosk(list, YoutubeExploreLinkHandlerFactory.SHORTS,
                    (id, lh) -> new YoutubeShortsFeedExtractor(this, lh, id));
            list.setDefaultKiosk(YoutubeExploreLinkHandlerFactory.HYPE.getKioskId());
        } catch (final Exception e) {
            throw new ExtractionException(e);
        }

        return list;
    }

    @Override
    public SubscriptionExtractor getSubscriptionExtractor() {
        return new YoutubeSubscriptionExtractor(this);
    }

    @Nonnull
    @Override
    public FeedExtractor getFeedExtractor(final String channelUrl) throws ExtractionException {
        return new YoutubeFeedExtractor(this, getChannelLHFactory().fromUrl(channelUrl));
    }

    @Override
    public ListLinkHandlerFactory getCommentsLHFactory() {
        return YoutubeCommentsLinkHandlerFactory.getInstance();
    }

    @Override
    public CommentsExtractor getCommentsExtractor(final ListLinkHandler urlIdHandler)
            throws ExtractionException {
        return new YoutubeCommentsExtractor(this, urlIdHandler);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Warm up
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * Prepares the data which the first stream extraction needs and which is the same for all of
     * them, and opens the connections which it will use, so that the first video is not slower
     * than the following ones.
     *
     * <p>
     * Call it once from a background thread when the application starts, after initializing
     * {@link org.schabi.newpipe.extractor.NewPipe}. It blocks until the work is done, and uses
     * {@link #getLocalization()} and {@link #getContentCountry()}, which is what extractors use
     * unless they are told otherwise. Calling it is optional, and a failure here does not prevent
     * extractions, which will fetch what is missing themselves.
     * </p>
     *
     * @throws IOException         if a network request fails
     * @throws ExtractionException if YouTube returns something unexpected
     */
    public void warmUp() throws IOException, ExtractionException {
        YoutubeStreamHelper.warmUp(getLocalization(), getContentCountry());
    }

    /**
     * Tells the service that the application is on another network now, such as after a VPN was
     * switched on or off or changed its server, or after moving from Wi-Fi to mobile data.
     *
     * <p>
     * What was learned over the old network may not be right for the new one: the
     * {@code visitorData} which YouTube gave was for the old address and may be rejected, and a
     * client which was refused because of that address may be accepted now, so the clients that
     * were put last after failing are tried in their order again. It does not use the network, so
     * the connections which the application keeps have to be closed by the application, and
     * {@link #warmUp()} can be called again after this.
     * </p>
     *
     * <p>
     * The links of the streams that were extracted before also work from the old address only, so
     * the application should not keep using them.
     * </p>
     */
    public void onNetworkChanged() {
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeSafariHls.clearPlaybackFailures();
        YoutubePlaybackRecovery.clearFailures();
        YoutubeStreamHelper.clearClientHealth();
    }

    /**
     * Makes the extractor use values which were published after it was released, such as the
     * version which a player client claims to be, or which clients are used. See
     * {@link YoutubeRemoteConfig} for what the document says.
     *
     * <p>
     * The extractor does not download the document, the application does. It should apply the last
     * valid one it has kept as soon as it starts, then try to fetch a newer one and keep that if
     * this method returns {@code true}.
     * </p>
     *
     * @param json the document
     * @return {@code true} if it is now in use, {@code false} if it is valid but not newer than
     * the one in use
     * @throws ParsingException if the document is not valid, in which case nothing changes
     */
    public boolean applyRemoteConfig(@Nonnull final String json) throws ParsingException {
        return YoutubeRemoteConfig.apply(json);
    }

    /**
     * @return the revision of the document of {@link #applyRemoteConfig(String)} which is in use,
     * or {@code -1} if there is none
     */
    public int getRemoteConfigRevision() {
        return YoutubeRemoteConfig.getAppliedRevision();
    }

    /**
     * Sets the JavaScript runtime which the challenges that YouTube hides in its player are
     * solved with. Without one the extractor can only use the streams which have none, which
     * excludes the clients which take an account, so age restricted videos can not be played.
     * See {@link YoutubeJavaScriptRuntime} for what it must be able to run.
     *
     * @param runtime the runtime, or {@code null} for none
     */
    public void setJavaScriptRuntime(@Nullable final YoutubeJavaScriptRuntime runtime) {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(runtime);
    }

    /**
     * Sets where what is made from the JavaScript players is kept, which takes a long time to
     * make. It is in memory by default. See {@link YoutubePreprocessedPlayerStore}.
     *
     * @param store the store, or {@code null} for the one in memory
     */
    public void setPreprocessedPlayerStore(@Nullable final YoutubePreprocessedPlayerStore store) {
        YoutubeJavaScriptPlayerManager.setPreprocessedPlayerStore(store);
    }

    /**
     * Prepares the current JavaScript player, which takes a long time the first time for a version
     * of it, so that the first video which needs it does not have to wait. Meant to be called from
     * a background thread, for instance when the application starts, if the user is signed in.
     *
     * @throws ParsingException if there is no runtime, or the player could not be prepared
     */
    public void prepareJavaScriptPlayer() throws ParsingException {
        YoutubeJavaScriptPlayerManager.prepareCurrentPlayer();
    }

    /**
     * Sets a listener which is told what the extraction of streams does: which client was asked,
     * what it answered, and what took how long, as short lines of text. It is meant to be logged
     * in debug builds, to find out why a video can not be played. Nothing is said about the
     * account of the user, only about clients and answers.
     *
     * @param listener the listener, or {@code null} for none
     */
    public void setDiagnosticsListener(
            @Nullable final Consumer<String> listener) {
        YoutubeDiagnostics.setListener(listener);
    }

    /**
     * Sets who the requests to the website of YouTube are made as. See
     * {@link YoutubeAuthProvider}. Without one, or while it has no cookies, they are anonymous.
     *
     * <p>
     * Call {@link #onAccountChanged()} when the user signs in or out.
     * </p>
     *
     * @param provider the provider, or {@code null} for none
     */
    public void setAuthProvider(@Nullable final YoutubeAuthProvider provider) {
        YoutubeAuth.setProvider(provider);
        onAccountChanged();
    }

    /**
     * @return whether the provider currently has an account, which does not mean that YouTube
     * accepts it, see {@link #getAccountInfo()}
     */
    public boolean isSignedIn() {
        return YoutubeAuth.isSignedIn();
    }

    /**
     * Forgets what was learnt while the previous account, or nobody, was signed in. To be called
     * after the user signs in or out.
     */
    public void onAccountChanged() {
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeSafariHls.clearPlaybackFailures();
        YoutubePlaybackRecovery.clearFailures();
    }

    /**
     * Asks YouTube who is signed in, which is also the way to know that it accepts the session.
     *
     * @return the account
     * @throws NotSignedInException if there is no account, or YouTube does not accept it
     */
    @Nonnull
    public YoutubeAccountInfo getAccountInfo() throws IOException, ExtractionException {
        return YoutubeAccountHelper.getAccountInfo(getLocalization(), getContentCountry());
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Localization
    //////////////////////////////////////////////////////////////////////////*/

    // https://www.youtube.com/picker_ajax?action_language_json=1
    private static final List<Localization> SUPPORTED_LANGUAGES = Localization.listFrom(
            "en-GB"
            /*"af", "am", "ar", "az", "be", "bg", "bn", "bs", "ca", "cs", "da", "de",
            "el", "en", "en-GB", "es", "es-419", "es-US", "et", "eu", "fa", "fi", "fil", "fr",
            "fr-CA", "gl", "gu", "hi", "hr", "hu", "hy", "id", "is", "it", "iw", "ja",
            "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn",
            "mr", "ms", "my", "ne", "nl", "no", "pa", "pl", "pt", "pt-PT", "ro", "ru",
            "si", "sk", "sl", "sq", "sr", "sr-Latn", "sv", "sw", "ta", "te", "th", "tr",
            "uk", "ur", "uz", "vi", "zh-CN", "zh-HK", "zh-TW", "zu"*/
    );

    // https://www.youtube.com/picker_ajax?action_country_json=1
    private static final List<ContentCountry> SUPPORTED_COUNTRIES = ContentCountry.listFrom(
            "DZ", "AR", "AU", "AT", "AZ", "BH", "BD", "BY", "BE", "BO", "BA", "BR", "BG", "KH",
            "CA", "CL", "CO", "CR", "HR", "CY", "CZ", "DK", "DO", "EC", "EG", "SV", "EE", "FI",
            "FR", "GE", "DE", "GH", "GR", "GT", "HN", "HK", "HU", "IS", "IN", "ID", "IQ", "IE",
            "IL", "IT", "JM", "JP", "JO", "KZ", "KE", "KW", "LA", "LV", "LB", "LY", "LI", "LT",
            "LU", "MY", "MT", "MX", "ME", "MA", "NP", "NL", "NZ", "NI", "NG", "MK", "NO", "OM",
            "PK", "PA", "PG", "PY", "PE", "PH", "PL", "PT", "PR", "QA", "RO", "RU", "SA", "SN",
            "RS", "SG", "SK", "SI", "ZA", "KR", "ES", "LK", "SE", "CH", "TW", "TZ", "TH", "TN",
            "TR", "UG", "UA", "AE", "GB", "US", "UY", "VE", "VN", "YE", "ZW"
    );

    @Override
    public List<Localization> getSupportedLocalizations() {
        return SUPPORTED_LANGUAGES;
    }

    @Override
    public List<ContentCountry> getSupportedCountries() {
        return SUPPORTED_COUNTRIES;
    }

    /**
     * Controls whether compatible country metadata (timezone offset and localized search
     * suggestions) should follow the active {@link ContentCountry}.
     */
    public static void setMatchLanguageToCountry(final boolean enabled) {
        YoutubeCountryConfig.setMatchLanguageToCountry(enabled);
    }

    public static boolean isMatchLanguageToCountry() {
        return YoutubeCountryConfig.isMatchLanguageToCountry();
    }

    /**
     * Controls whether YouTube {@code search} requests omit signed-in account cookies so results
     * reflect the chosen {@link ContentCountry} without personal account bias.
     */
    public static void setAnonymousCountrySearch(final boolean enabled) {
        YoutubeCountryConfig.setAnonymousCountrySearch(enabled);
    }

    public static boolean isAnonymousCountrySearch() {
        return YoutubeCountryConfig.isAnonymousCountrySearch();
    }

    @Nonnull
    public static String getCountryLanguageCode(final String countryCode) {
        return YoutubeCountryConfig.getLanguageCode(countryCode);
    }

    public static int getCountryUtcOffsetMinutes(final String countryCode) {
        return YoutubeCountryConfig.getUtcOffsetMinutes(countryCode);
    }

    /**
     * Drops cached {@code visitorData} tokens so subsequent requests re-negotiate with YouTube
     * using the current country and localization settings.
     */
    public static void clearVisitorDataCache() {
        YoutubeStreamHelper.clearVisitorDataCache();
    }
}
