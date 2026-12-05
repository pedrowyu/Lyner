package souls

import (
    "bytes"
    "crypto/rand"
    "crypto/sha256"
    "encoding/base64"
    "encoding/hex"
    "encoding/json"
    "errors"
    "image"
    _ "image/jpeg"
    _ "image/png"
    "io"
    "net/http"
    "net/url"
    "os"
    "path/filepath"
    "strings"
    "sync"
    "time"
)

const inviteTTL = 24 * time.Hour
const maxConnections = 1000
const maxEditedTracks = 200
const maxArtworkBytes = 512 * 1024

type Playlist struct {
    Title string `json:"title"`
    Description string `json:"description"`
    Artwork string `json:"artwork,omitempty"`
    Tracks []PlaylistTrack `json:"tracks"`
    Revision uint64 `json:"revision"`
}
type View struct {
    ID string `json:"id"`
    Members []string `json:"members"`
    ExpiresAt int64 `json:"expiresAt,omitempty"`
    Match *Match `json:"match,omitempty"`
    Playlist *Playlist `json:"playlist,omitempty"`
}
type record struct {
    View View
    Tokens [2]string
    InviteHash string
    Pending *Profile
}
type Service struct {
    mu sync.Mutex
    file string
    rows map[string]record
    now func() time.Time
}

func OpenService(file string) (*Service,error) {
    if file == "" { return nil,errors.New("Souls requires a persistent data file") }
    s := &Service{file:file,rows:make(map[string]record),now:time.Now}
    data,err := os.ReadFile(file)
    if err == nil {
        if err=json.Unmarshal(data,&s.rows); err != nil || s.rows==nil { return nil,errors.New("invalid Souls data file") }
    } else if !os.IsNotExist(err) { return nil,err }
    if err=s.Sweep(); err!=nil { return nil,err }
    return s,nil
}
func secret() (string,error) {
    b:=make([]byte,32)
    if _,err:=rand.Read(b);err!=nil{return "",err}
    return hex.EncodeToString(b),nil
}
func digest(v string) string { h:=sha256.Sum256([]byte(v));return hex.EncodeToString(h[:]) }
func isSecret(v string) bool {
    if len(v)!=64{return false}
    _,err:=hex.DecodeString(v)
    return err==nil
}
func (s *Service) save(rows map[string]record) error {
    data,err:=json.Marshal(rows)
    if err!=nil{return err}
    dir:=filepath.Dir(s.file)
    f,err:=os.CreateTemp(dir,".souls-*")
    if err!=nil{return err}
    defer os.Remove(f.Name())
    if _,err=f.Write(data);err==nil{err=f.Sync()}
    closeErr:=f.Close()
    if err!=nil{return err};if closeErr!=nil{return closeErr}
    if err=os.Rename(f.Name(),s.file);err!=nil{return err}
    s.rows=rows
    return nil
}
func (s *Service) copyRows() map[string]record {
    rows:=make(map[string]record,len(s.rows))
    for id,r:=range s.rows{rows[id]=r}
    return rows
}
func (s *Service) Sweep() error {
    s.mu.Lock();defer s.mu.Unlock()
    rows:=s.copyRows()
    changed:=false
    for id,r:=range rows{
        if r.Pending!=nil && r.View.ExpiresAt<=s.now().Unix(){delete(rows,id);changed=true}
    }
    if changed{return s.save(rows)}
    return nil
}
func reply(w http.ResponseWriter,status int,v any) {
    w.Header().Set("Content-Type","application/json")
    w.Header().Set("Cache-Control","no-store")
    w.WriteHeader(status)
    _=json.NewEncoder(w).Encode(v)
}
func fail(w http.ResponseWriter,status int,msg string){reply(w,status,map[string]string{"message":msg})}
func decode(w http.ResponseWriter,r *http.Request,v any) bool {
    r.Body=http.MaxBytesReader(w,r.Body,1024*1024)
    defer r.Body.Close()
    d:=json.NewDecoder(r.Body);d.DisallowUnknownFields()
    if err:=d.Decode(v);err!=nil{fail(w,400,"Invalid request");return false}
    if d.Decode(&struct{}{})!=io.EOF{fail(w,400,"Expected one JSON object");return false}
    return true
}
func clean(v string,n int) bool {return len(v)<=n && !strings.ContainsRune(v,0)}
func httpsArtwork(v string) bool {
    if v==""{return true}
    u,err:=url.Parse(v)
    return err==nil && len(v)<=2048 && u.Scheme=="https" && u.Host!="" && u.User==nil
}
func validProfile(p Profile) bool {
    if strings.TrimSpace(p.Name)=="" || !clean(p.Name,120) || len(p.Tracks)==0 || len(p.Tracks)>MaxTracks || len(p.Artists)>MaxArtists{return false}
    for _,t:=range p.Tracks{
        if !validTrack(t) || t.Weight<=0 || t.Weight>315360000000{return false}
    }
    for _,a:=range p.Artists{
        if strings.TrimSpace(a.Name)=="" || !clean(a.Name,300) || !httpsArtwork(a.Artwork) || a.Weight<=0 || a.Weight>315360000000{return false}
    }
    return true
}
func validTrack(t Track) bool {
    return strings.TrimSpace(t.ID)!="" && clean(t.ID,128) && strings.TrimSpace(t.Title)!="" && clean(t.Title,500) && clean(t.Artist,500) && httpsArtwork(t.Artwork)
}
func validCover(v string) bool {
    if v==""{return true}
    parts:=strings.SplitN(v,",",2)
    if len(parts)!=2 || (parts[0]!="data:image/jpeg;base64" && parts[0]!="data:image/png;base64"){return false}
    b,err:=base64.StdEncoding.DecodeString(parts[1])
    if err!=nil || len(b)>maxArtworkBytes{return false}
    cfg,kind,err:=image.DecodeConfig(bytes.NewReader(b))
    return err==nil && parts[0]=="data:image/"+kind+";base64" && cfg.Width>0 && cfg.Height>0 && cfg.Width<=2048 && cfg.Height<=2048
}
type submission struct {
    Consent bool `json:"consent"`
    Profile Profile `json:"profile"`
    Invite string `json:"invite,omitempty"`
}
type membership struct {
    View View `json:"view"`
    Token string `json:"token"`
    Invite string `json:"invite,omitempty"`
}
func (s *Service) Register(mux *http.ServeMux) {
    mux.HandleFunc("GET /souls", invitePage)
    mux.HandleFunc("GET /api/souls/health",func(w http.ResponseWriter,r *http.Request){reply(w,200,map[string]bool{"ok":true})})
    mux.HandleFunc("POST /api/souls",s.create)
    mux.HandleFunc("POST /api/souls/accept",s.accept)
    mux.HandleFunc("GET /api/souls/{id}",s.get)
    mux.HandleFunc("PUT /api/souls/{id}/playlist",s.edit)
    mux.HandleFunc("DELETE /api/souls/{id}",s.leave)
}
func (s *Service) create(w http.ResponseWriter,r *http.Request) {
    var req submission
    if !decode(w,r,&req){return}
    if !req.Consent || !validProfile(req.Profile){fail(w,422,"Consent and listening history required");return}
    if err:=s.Sweep();err!=nil{fail(w,503,"Storage unavailable");return}
    id,e1:=secret(); token,e2:=secret(); invite,e3:=secret()
    if e1!=nil||e2!=nil||e3!=nil{fail(w,503,"Unable to create invitation");return}
    s.mu.Lock();defer s.mu.Unlock()
    if len(s.rows)>=maxConnections{fail(w,503,"Souls capacity reached");return}
    row:=record{View:View{ID:id,Members:[]string{req.Profile.Name},ExpiresAt:s.now().Add(inviteTTL).Unix()},Tokens:[2]string{digest(token),""},InviteHash:digest(invite),Pending:&req.Profile}
    rows:=s.copyRows();rows[id]=row
    if err:=s.save(rows);err!=nil{fail(w,503,"Storage unavailable");return}
    reply(w,201,membership{View:row.View,Token:token,Invite:invite})
}
func (s *Service) accept(w http.ResponseWriter,r *http.Request) {
    var req submission
    if !decode(w,r,&req){return}
    if !req.Consent || !validProfile(req.Profile) || !isSecret(req.Invite){fail(w,422,"Consent, valid invite and listening history required");return}
    if err:=s.Sweep();err!=nil{fail(w,503,"Storage unavailable");return}
    token,err:=secret();if err!=nil{fail(w,503,"Unable to accept invitation");return}
    s.mu.Lock();defer s.mu.Unlock()
    hash:=digest(req.Invite)
    for id,row:=range s.rows{
        if row.InviteHash!=hash || row.Pending==nil || row.View.ExpiresAt<=s.now().Unix(){continue}
        result,err:=Compare(*row.Pending,req.Profile)
        if err!=nil{fail(w,422,"Insufficient listening history");return}
        row.View.Members=[]string{row.Pending.Name,req.Profile.Name}
        row.View.Match=&result
        row.View.Playlist=&Playlist{Title:row.Pending.Name+" + "+req.Profile.Name,Tracks:result.Playlist,Revision:1}
        row.View.ExpiresAt=0
        row.Pending=nil;row.InviteHash="";row.Tokens[1]=digest(token)
        rows:=s.copyRows();rows[id]=row
        if err=s.save(rows);err!=nil{fail(w,503,"Storage unavailable");return}
        reply(w,201,membership{View:row.View,Token:token})
        return
    }
    fail(w,404,"Invitation expired or already used")
}
func (s *Service) authorized(r *http.Request) (record,bool) {
    row,ok:=s.rows[r.PathValue("id")]
    token,has:=strings.CutPrefix(r.Header.Get("Authorization"),"Bearer ")
    if !ok||!has||!isSecret(token){return record{},false}
    h:=digest(token)
    if h!=row.Tokens[0] && h!=row.Tokens[1]{return record{},false}
    if row.Pending!=nil && row.View.ExpiresAt<=s.now().Unix(){return record{},false}
    return row,true
}
func (s *Service) get(w http.ResponseWriter,r *http.Request) {
    s.mu.Lock();defer s.mu.Unlock()
    row,ok:=s.authorized(r);if !ok{fail(w,404,"Souls not found");return}
    reply(w,200,row.View)
}
func (s *Service) edit(w http.ResponseWriter,r *http.Request) {
    var p Playlist
    if !decode(w,r,&p){return}
    if strings.TrimSpace(p.Title)=="" || !clean(p.Title,300)||!clean(p.Description,1000)||len(p.Tracks)>maxEditedTracks||!validCover(p.Artwork){fail(w,422,"Invalid playlist");return}
    seen:=map[string]bool{}
    for i:=range p.Tracks{
        t:=&p.Tracks[i]
        if !validTrack(t.Track)||seen[t.ID]{fail(w,422,"Invalid or duplicate track");return}
        seen[t.ID]=true;t.Weight=0
        if t.Source!="both"&&t.Source!="first"&&t.Source!="second"{t.Source="added"}
    }
    s.mu.Lock();defer s.mu.Unlock()
    row,ok:=s.authorized(r);if !ok{fail(w,404,"Souls not found");return}
    if row.View.Playlist==nil{fail(w,409,"Invitation pending");return}
    if p.Revision!=row.View.Playlist.Revision{fail(w,409,"Playlist changed; reload and retry");return}
    p.Revision++
    row.View.Playlist=&p
    rows:=s.copyRows();rows[row.View.ID]=row
    if err:=s.save(rows);err!=nil{fail(w,503,"Storage unavailable");return}
    reply(w,200,row.View)
}
func (s *Service) leave(w http.ResponseWriter,r *http.Request) {
    s.mu.Lock();defer s.mu.Unlock()
    row,ok:=s.authorized(r);if !ok{fail(w,404,"Souls not found");return}
    rows:=s.copyRows();delete(rows,row.View.ID)
    if err:=s.save(rows);err!=nil{fail(w,503,"Storage unavailable");return}
    reply(w,200,map[string]bool{"ok":true})
}
