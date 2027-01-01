package com.apple.android.music.playback.model;

public interface PlayerMediaItem {
    long getDuration();
    String getSubscriptionStoreId();
    String getAlbumSubscriptionStoreId();
    int getAlbumDiscNumber();
    int getAlbumTrackNumber();
}
