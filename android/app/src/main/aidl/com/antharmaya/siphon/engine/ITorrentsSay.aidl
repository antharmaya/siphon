package com.antharmaya.siphon.engine;

/** What torrents answer. Long texts come as the name of a file: a message between processes can't be large. */
oneway interface ITorrentsSay {
    void progress(String json);
    void log(String line);
    /** It can be steered from now on. */
    void ready();
    void inside(String packed, long rate);
    /** how: "done", "stopped" or "failed". */
    void ended(String how, String packed);
}
