package dev.hck.homecinema;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.BooleanSupplier;

/** Private source handle; never serialized into a network or UI response. */
interface PlaybackContent {
    long size();
    String mime();
    boolean permitted();
    default String historyKey(){return "";}
    InputStream open(MediaRange range, BooleanSupplier sessionAllowed)throws IOException;
}
