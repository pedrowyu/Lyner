// Souls runs as a separate service, never on the Party listener.
package main

import (
    "log"
    "net"
    "strings"
    "sync"
    "net/http"
    "os"
    "time"

    "github.com/KabirSinghBhatia/BitChord/backend/souls"
)

func main() {
    service,err:=souls.OpenService(os.Getenv("SOULS_DATA_FILE"))
    if err!=nil{log.Fatal(err)}
    mux:=http.NewServeMux()
    service.Register(mux)
    go func(){
        ticker:=time.NewTicker(time.Minute)
        defer ticker.Stop()
        for range ticker.C{if err:=service.Sweep();err!=nil{log.Print("Souls expiry sweep failed")}}
    }()
    addr:=os.Getenv("SOULS_LISTEN")
    if addr==""{addr="127.0.0.1:8091"}
    server:=&http.Server{Addr:addr,Handler:limitRequests(mux),ReadHeaderTimeout:5*time.Second,ReadTimeout:15*time.Second,WriteTimeout:15*time.Second,IdleTimeout:60*time.Second,MaxHeaderBytes:16*1024}
    log.Fatal(server.ListenAndServe())
}

type rateEntry struct { start time.Time; count int }

// Bounded per-address limiter. Trust X-Forwarded-For only from the local
// reverse proxy, which must overwrite it with its resolved client address.
func limitRequests(next http.Handler) http.Handler {
    var mu sync.Mutex
    entries:=make(map[string]rateEntry)
    return http.HandlerFunc(func(w http.ResponseWriter,r *http.Request){
        host,_,err:=net.SplitHostPort(r.RemoteAddr)
        if err!=nil{host=r.RemoteAddr}
        if ip:=net.ParseIP(host);ip!=nil && ip.IsLoopback(){
            forwarded:=strings.TrimSpace(r.Header.Get("X-Forwarded-For"))
            if parsed:=net.ParseIP(forwarded);parsed!=nil{host=parsed.String()}
        }
        // Read-only health checks do not consume client quota.
        if r.URL.Path=="/api/souls/health"{next.ServeHTTP(w,r);return}
        now:=time.Now()
        mu.Lock()
        e:=entries[host]
        if now.Sub(e.start)>=time.Minute{
            if len(entries)>=8192{
                for k,v:=range entries{if now.Sub(v.start)>=time.Minute{delete(entries,k)}}
            }
            if len(entries)>=8192 && e.start.IsZero(){
                mu.Unlock();http.Error(w,"Service busy",http.StatusServiceUnavailable);return
            }
            e=rateEntry{start:now}
        }
        e.count++
        entries[host]=e
        mu.Unlock()
        if e.count>90{w.Header().Set("Retry-After","60");http.Error(w,"Rate limit exceeded",http.StatusTooManyRequests);return}
        next.ServeHTTP(w,r)
    })
}
