package com.antharmaya.siphon.engine;

import com.antharmaya.siphon.engine.ITorrentsSay;

/** What the app asks of torrents, which run in a process of their own. Only [reach] is waited for; answers to the rest come through [say]. */
interface ITorrents {
    oneway void look(String id, String magnet, ITorrentsSay say);
    /** chosen: 1-based; empty is all of them. */
    oneway void download(String id, String magnet, in int[] chosen, String dir, int limitKb, ITorrentsSay say);
    oneway void stop(String id);
    oneway void limit(String id, int kb);
    oneway void watch(String id, boolean on);
    oneway void inOrder(String id, boolean on);
    oneway void limits(String id, int downKb, int upKb);
    oneway void morePeople(String id);
    oneway void turn(String id, int file, String turn);
    /** How many bytes of a file are here in one piece from a place on. That place, and what follows, comes first from now on. */
    long reach(String id, int file, long at);
}
