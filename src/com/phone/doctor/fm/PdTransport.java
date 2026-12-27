package com.phone.doctor.fm;

import java.io.IOException;

/** Carries one HTTP request over some link. Internet relay originally written by שלמה רביב. */
interface PdTransport {
    void abort(PdUpstream.Call call);

    PdUpstream.Res exchange(PdUpstream.Req req, PdUpstream.Call call) throws IOException;
}
