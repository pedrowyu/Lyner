package souls

import (
    "bytes"
    "encoding/json"
    "net/http"
    "net/http/httptest"
    "path/filepath"
    "testing"
    "time"
)

func call(t *testing.T, h http.Handler, method,path,token string, body any, status int, out any) {
    t.Helper()
    data,_:=json.Marshal(body)
    req:=httptest.NewRequest(method,path,bytes.NewReader(data))
    if token!=""{req.Header.Set("Authorization","Bearer "+token)}
    w:=httptest.NewRecorder()
    h.ServeHTTP(w,req)
    if w.Code!=status{t.Fatalf("%s %s: got %d, want %d: %s",method,path,w.Code,status,w.Body.String())}
    if out!=nil{if err:=json.Unmarshal(w.Body.Bytes(),out);err!=nil{t.Fatal(err)}}
}
func TestServiceLifecycle(t *testing.T) {
    file:=filepath.Join(t.TempDir(),"souls.json")
    s,err:=OpenService(file);if err!=nil{t.Fatal(err)}
    mux:=http.NewServeMux();s.Register(mux)
    a,b:=profile("a","shared"),profile("b","shared");a.Name="First";b.Name="Second"
    var first,second membership
    call(t,mux,"POST","/api/souls","",submission{Profile:a},422,nil)
    call(t,mux,"POST","/api/souls","",submission{Consent:true,Profile:a},201,&first)
    path:="/api/souls/"+first.View.ID
    call(t,mux,"GET",path,"",nil,404,nil)
    call(t,mux,"POST","/api/souls/accept","",submission{Consent:true,Profile:b,Invite:first.Invite},201,&second)
    call(t,mux,"POST","/api/souls/accept","",submission{Consent:true,Profile:b,Invite:first.Invite},404,nil)
    var view View
    call(t,mux,"GET",path,first.Token,nil,200,&view)
    if view.Match==nil||view.Match.Percent!=50||view.Playlist==nil||len(view.Members)!=2{t.Fatalf("wrong view %+v",view)}
    if s.rows[view.ID].Pending!=nil||s.rows[view.ID].InviteHash!=""{t.Fatal("private data retained after match")}
    p:=*view.Playlist;p.Title="New title"
    call(t,mux,"PUT",path+"/playlist",second.Token,p,200,&view)
    call(t,mux,"PUT",path+"/playlist",first.Token,p,409,nil)
    restored,err:=OpenService(file);if err!=nil{t.Fatal(err)}
    fresh:=http.NewServeMux();restored.Register(fresh)
    call(t,fresh,"GET",path,first.Token,nil,200,&view)
    if view.Playlist.Title!="New title"||view.Playlist.Revision!=2{t.Fatal("edit not persisted")}
    call(t,fresh,"DELETE",path,second.Token,nil,200,nil)
    call(t,fresh,"GET",path,first.Token,nil,404,nil)
}
func TestInviteExpiry(t *testing.T) {
    s,err:=OpenService(filepath.Join(t.TempDir(),"souls.json"));if err!=nil{t.Fatal(err)}
    now:=time.Now();s.now=func()time.Time{return now}
    mux:=http.NewServeMux();s.Register(mux)
    p:=profile("a");p.Name="First"
    var member membership
    call(t,mux,"POST","/api/souls","",submission{Consent:true,Profile:p},201,&member)
    now=now.Add(25*time.Hour)
    if err:=s.Sweep();err!=nil{t.Fatal(err)}
    call(t,mux,"POST","/api/souls/accept","",submission{Consent:true,Profile:p,Invite:member.Invite},404,nil)
}
