package main

import (
    "net/http"
    "net/http/httptest"
    "testing"
)

func TestRateLimit(t *testing.T) {
    h:=limitRequests(http.HandlerFunc(func(w http.ResponseWriter,r *http.Request){w.WriteHeader(204)}))
    for i:=0;i<91;i++{
        r:=httptest.NewRequest("GET","/api/souls/example",nil)
        r.RemoteAddr="192.0.2.1:12345"
        // Untrusted clients must not evade the limit via forged headers.
        r.Header.Set("X-Forwarded-For","192.0.2.2")
        w:=httptest.NewRecorder();h.ServeHTTP(w,r)
        want:=204;if i==90{want=429}
        if w.Code!=want{t.Fatalf("request %d: got %d, want %d",i,w.Code,want)}
    }
    r:=httptest.NewRequest("GET","/api/souls/health",nil)
    r.RemoteAddr="192.0.2.1:12345"
    w:=httptest.NewRecorder();h.ServeHTTP(w,r)
    if w.Code!=204{t.Fatalf("health check blocked: %d",w.Code)}
}
