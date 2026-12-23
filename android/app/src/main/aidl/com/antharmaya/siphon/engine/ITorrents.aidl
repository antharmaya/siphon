package com.antharmaya.siphon.engine;

import com.antharmaya.siphon.engine.ITorrentsSay;

/** What the app asks of torrents, which run in a process of their own. Nothing here waits; answers come through [say]. */
oneway interface ITorrents {
    void look(String id, String magnet, ITorrentsSay say);
    /** chosen: 1-based; empty is all of them. */
    void download(String id, String magnet, in int[] chosen, String dir, int limitKb, ITorrentsSay say);
    void stop(String id);
    void limit(String id, int kb);
    void watch(String id, boolean on);
    void inOrder(String id, boolean on);
    void limits(String id, int downKb, int upKb);
    void morePeople(String id);
    void turn(String id, int file, String turn);
}
