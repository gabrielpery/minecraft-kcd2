-- Test worlds only. Read each native frame independently of the bridge's
-- interpolation. Same inspected Tools 1.5.5 bindings as movement_session.lua
-- (GetWorldPos, System.GetViewCameraPos, GetCurrTime, Script timers).
-- Nothing here writes the player, camera or movement state.
MineCome=MineCome or {}
local active
local unpack=unpack or table.unpack
local function valid(x)return type(x)=='number' and x==x and math.abs(x)<10000000 end
local function point(v)return v and valid(v.x) and valid(v.y) and valid(v.z)end
local function owner(run)
 local m=MineCome._gameplay_movement;local p=m and m.active
 if p and p.run==run and p.entity==player and player and p.id==player.id and
    not p.terminal and not p.stopping and not p.lifecycle then return p end
end
local function schedule(s)
 local tag={};s.tag=tag
 local ok,id=pcall(Script.SetTimerForFunction,1,'MineCome_FrameSampler',tag,true)
 if not ok or not id then active=nil;return false end
 return true
end
local function flush(s)
 active=nil
 -- Keep formatting and logging off the measured path.
 if s.shot then
  System.LogAlways(string.format('[MineComeGlideShot] {"schema":1,"run":"%s","receipt":%.7f,"observed":%.7f,"seq":%d,"from":[%.6f,%.6f,%.6f],"motion":[%.6f,%.6f,%.6f],"result":"%s"}',
   s.run,unpack(s.shot)))
 end
 local rows={}
 for i,row in ipairs(s.samples)do
  rows[#rows+1]=string.format('[%.7f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%d,%.3f,%.7f,%.7f,%d,%d,%.7f]',unpack(row))
  if #rows==12 or i==#s.samples then
   System.LogAlways(string.format('[MineComeFrameSample] {"schema":1,"run":"%s","first":%d,"count":%d,"samples":[%s]}',
    s.run,i-#rows+1,#s.samples,table.concat(rows,',')))
   rows={}
  end
 end
end
local function observe(s,p,t)
 local q=p.latest
 if not q or not p.segment then return true end
 if s.flight and not s.shot then
  local c=MineCome._gameplay_combat;c=c and c.active
  local last=c and c.run==s.run and c.projectile_last
  local r=last and last.request
  if r and r[4]==1 and r[11]=='glide' and valid(c.received) then
   -- First frame after the trace, not a second raycast. Keep the
   -- original receipt clock to distinguish a late pose from a miss.
   s.shot={c.received,t,q.seq,r[5],r[6],r[7],r[12],r[13],r[14],last.result}
  end
 end
 local g=q.target
 if not point(g) then return false end
 local dx,dy=g.x-s.x,g.y-s.y
 if not s.start then
  -- Ignore the independent start/stop latency pulses, and the inventory
  -- hold before a rocket. Never collect a stationary takeoff as flight.
  if s.flight then
   if not q.gliding or dx*dx+dy*dy<64 or q.stationary then return true end
  elseif q.gliding or dx*dx+dy*dy<1.44 then return true end
  s.start=t;s.moved=t
 end
 -- The optional 32 m walk lasts about eight seconds. Keep the flight
 -- budget, sample cap, stationary cutoff and absolute deadline intact.
 if q.gliding~=s.flight or t-s.start>(s.flight and 5 or 12) or #s.samples>=1400 then return false end
 if not q.stationary then s.moved=t end
 if t-s.moved>.36 then return false end
 local a=player:GetWorldPos();local b=System.GetViewCameraPos()
 if not point(a) or not point(b) then return false end
 s.samples[#s.samples+1]={t,a.x,a.y,a.z,b.x,b.y,b.z,g.x,g.y,g.z,q.seq,q.source_ms,q.received,p.segment.duration,
    q.falling and 1 or 0,q.stationary and 1 or 0,p.last_clock}
 return true
end
function MineCome_FrameSampler(tag)
 local s=active;if not s or s.tag~=tag then return end
 s.tag=nil
 local p=owner(s.run);local t=System.GetCurrTime()
 if not p or p~=s.owner or not valid(t) or t<s.last or t>s.deadline then return flush(s) end
 if t>s.last then
  s.last=t
  local ok,more=pcall(observe,s,p,t)
  if not ok or not more then return flush(s) end
 end
 schedule(s)
end
function MineCome.GameplayMeasureFrames(run,flight)
 if active or type(run)~='string' or #run~=32 or not run:match('^[0-9a-f]+$') or type(flight)~='boolean' then return false end
 local p=owner(run);if not p then return false end
 local a=player:GetWorldPos();local t=System.GetCurrTime()
 if not point(a) or not valid(t)then return false end
 active={owner=p,run=run,x=a.x,y=a.y,last=t,deadline=t+65,samples={},flight=flight}
 return schedule(active)
end
