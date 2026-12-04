// Souls runs as a separate service, never on the Party listener.
package main

import (
    "log"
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
    server:=&http.Server{Addr:addr,Handler:mux,ReadHeaderTimeout:5*time.Second,ReadTimeout:15*time.Second,WriteTimeout:15*time.Second,IdleTimeout:60*time.Second,MaxHeaderBytes:16*1024}
    log.Fatal(server.ListenAndServe())
}
