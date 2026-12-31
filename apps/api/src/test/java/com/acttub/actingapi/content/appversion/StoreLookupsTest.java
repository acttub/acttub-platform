package com.acttub.actingapi.content.appversion;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StoreLookupsTest {

    @Test
    void 플랫폼마다_그_스토어를_보고_닿지_않으면_모른다() {
        AppStoreLookup appStore = new AppStoreLookup("http://127.0.0.1:1/lookup", "6793056855", "com.acttub.app",
                AppStoreLookup.builder());
        PlayProductionTrack play = new PlayProductionTrack("", "com.acttub.app", "http://127.0.0.1:1/",
                AppStoreLookup.builder());
        StoreLookups stores = new StoreLookups(appStore, play);

        assertThat(stores.live(StorePlatform.IOS)).isEmpty();
        assertThat(stores.live(StorePlatform.ANDROID)).isEmpty();
        assertThat(stores.configured(StorePlatform.ANDROID)).isFalse();

        PlayProductionTrack broken = new PlayProductionTrack("not-json", "com.acttub.app", "http://127.0.0.1:1/",
                AppStoreLookup.builder());
        assertThat(new StoreLookups(appStore, broken).configured(StorePlatform.ANDROID)).isTrue();
    }
}
