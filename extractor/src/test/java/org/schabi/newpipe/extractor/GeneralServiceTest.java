package org.schabi.newpipe.extractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.schabi.newpipe.extractor.NewPipe.getServiceByUrl;
import static org.schabi.newpipe.extractor.ServiceList.YouTube;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;

import java.util.HashSet;
import java.util.List;

public class GeneralServiceTest {
    @Test
    public void getAllServicesTest() {
        assertEquals(List.of(YouTube), NewPipe.getServices());
        assertEquals(List.of(YouTube), ServiceList.all());
    }

    @Test
    public void testAllServicesHaveDifferentId() {
        final HashSet<Integer> servicesId = new HashSet<>();
        for (final StreamingService streamingService : NewPipe.getServices()) {
            final String errorMsg =
                    "There are services with the same id = " + streamingService.getServiceId()
                            + " (current service > " + streamingService.getServiceInfo().getName() + ")";

            assertTrue(servicesId.add(streamingService.getServiceId()), errorMsg);
        }
    }

    @Test
    public void getServiceWithId() throws Exception {
        assertEquals(0, YouTube.getServiceId());
        assertEquals(YouTube, NewPipe.getService(0));
    }

    @Test
    public void getServiceWithUrl() throws Exception {
        assertEquals(YouTube, getServiceByUrl("https://www.youtube.com/watch?v=_r6CgaFNAGg"));
        assertEquals(YouTube, getServiceByUrl("https://www.youtube.com/channel/UCi2bIyFtz-JdI-ou8kaqsqg"));
        assertEquals(YouTube, getServiceByUrl("https://www.youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH"));
        assertEquals(YouTube, getServiceByUrl("https://www.google.it/url?sa=t&rct=j&q=&esrc=s&cd=&cad=rja&uact=8&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3DHu80uDzh8RY&source=video"));
    }

    @Test
    public void removedServicesAreNotAvailable() {
        for (final int serviceId : List.of(1, 2, 3, 4)) {
            assertThrows(ExtractionException.class, () -> NewPipe.getService(serviceId));
        }
        for (final String serviceName : List.of("SoundCloud", "media.ccc.de", "PeerTube", "Bandcamp")) {
            assertThrows(ExtractionException.class, () -> NewPipe.getService(serviceName));
        }
        for (final String url : List.of(
                "https://soundcloud.com/pegboardnerds",
                "https://media.ccc.de/v/33c3-8429-art_of_reverse_engineering",
                "https://framatube.org/w/9c9de5e8-0a1e-484a-b099-e80766180a6d",
                "https://npet.bandcamp.com/track/track-1",
                "https://www.google.com/url?sa=t&url=https%3A%2F%2Fsoundcloud.com%2Fciaoproduction")) {
            assertThrows(ExtractionException.class, () -> getServiceByUrl(url));
        }
    }
}
