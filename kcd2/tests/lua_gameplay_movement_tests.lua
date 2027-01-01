-- SPDX-License-Identifier: GPL-3.0-or-later
-- Standalone engine-binding simulation, never live game evidence.
local A,B=string.rep('a',32),string.rep('b',32)
local passed=0
local function eq(a,b)assert(a==b,'got '..tostring(a)..', expected '..tostring(b))end
local function test(name,fn)local ok,err=pcall(fn);if not ok then error(name..': '..tostring(err),0)end;passed=passed+1;print('PASS '..name)end
local function copy(v)return{x=v.x,y=v.y,z=v.z}end
local function fixture()
 local f={time=10,position={x=1,y=2,z=3},velocity={x=0,y=0,z=0},timers={},logs={},raw_logs={},writes=0,serial=0,callback=false}
 Physics=nil;CryAction=nil;ent_all=15;ent_terrain=1;ent_static=nil
 local retained={marker='untouched'};MineCome={_movement_probe=retained}
 player={id=17,actor={IsDead=function()return false end,IsUnconscious=function()return false end,GetLinkedEntity=function()return nil end},
  player={IsSitting=function()return false end,IsLaying=function()return false end},human={IsMounted=function()return false end},
  GetWorldPos=function()return copy(f.position)end,GetVelocity=function()return copy(f.velocity)end,
  SetWorldPos=function(_,v)eq(f.callback,true);f.position=copy(v);f.writes=f.writes+1;if f.write_error then error('write failed')end end}
 System={GetCurrTime=function()return f.time end,GetViewCameraPos=function()local v=copy(f.position);v.z=v.z+1.6;return v end,
  GetViewCameraDir=function()return{x=0,y=1,z=0}end,GetViewCameraUpDir=function()return{x=0,y=0,z=1}end,GetViewCameraFov=function()return 1 end,
  LogAlways=function(v)f.raw_logs[#f.raw_logs+1]=v;if v:find('[MineComeGameplayMovement] ',1,true)==1 then f.logs[#f.logs+1]=v end end}
 Script={SetTimerForFunction=function(ms,name,data,pause)eq(pause,true);f.serial=f.serial+1;if f.fail_timer==f.serial then return nil end
   f.timers[f.serial]={name=name,data=data,ms=ms,alive=true};return f.serial end,
  KillTimer=function(id)assert(f.timers[id] and f.timers[id].alive,'unowned timer');f.timers[id].alive=false end}
 dofile(MINECOME_MODULE_PATH);eq(MineCome._movement_probe,retained);eq(f.serial,0);eq(f.writes,0)
 function f:begin(run,duration)return MineCome.GameplayMovementBegin(run or A,duration or 86400000,-10,10,-10,10,-10,10)end
 function f:pose(seq,source,x,y,z,mode,generation,eye_height,gliding)return MineCome.GameplayMovementPose(A,seq,source,x,y,z,mode,mode~=nil and (generation or 1) or nil,nil,nil,nil,nil,nil,eye_height,gliding)end
 function f:fire(slot,advance)
  local event;for _,e in pairs(self.timers)do if e.alive and e.data.slot==slot then event=e;break end end
  assert(event,'missing timer '..tostring(slot));event.alive=false;self.time=self.time+(advance or 0);self.callback=true
  if self.pending_camera~=nil then self.camera=self.pending_camera or nil;self.pending_camera=nil end
  local ok,result=pcall(_G[event.name],event.data);self.callback=false;assert(ok,result);return result
 end
 function f:activeTimers()local n=0;for _,e in pairs(self.timers)do if e.alive then n=n+1 end end;return n end
 function f:lastReason(reason)assert(self.logs[#self.logs]:find('"result":"'..reason..'"',1,true),self.logs[#self.logs])end
 return f
end
test('load and refused begin leave native state untouched',function()
 local f=fixture();eq(f:begin('bad'),false);eq(f:begin(A,86400001),false)
 f.position.x=20;eq(f:begin(),false);eq(f.serial,0);eq(f.writes,0)
 f.position.x=1;player.actor.IsDead=function()return true end;eq(f:begin(),false);eq(f.serial,0)
end)
test('saved position resumes within coverage and normal stop leaves it there',function()
 local f=fixture();eq(f:begin(),true);eq(f.timers[1].ms,86400000);eq(f:pose(1,0,8,8,3),true);eq(f.writes,0)
 f:fire('tick',.01);eq(f.position.x,8);eq(f.position.y,8);eq(f.writes,1)
 eq(MineCome.GameplayMovementEnd(A),true);eq(f.position.x,8);eq(f:activeTimers(),0);f:lastReason('explicit_stop')
 eq(MineCome.GameplayMovementEnd(A),true);eq(f.writes,1)
end)
test('continuous session outlives all demo cutoffs without origin teleport',function()
 local f=fixture();eq(f:begin(),true);eq(f:pose(1,0,1,2,3),true);f:fire('tick',.001)
 for i=2,501 do eq(f:pose(i,(i-1)*50,1+(i-1)*.01,2,3),true);f:fire('tick',.05)end
 assert(f.time>35);assert(MineCome._gameplay_movement.active);assert(f.position.x>5.9);assert(f.position.x<6.01)
 eq(MineCome.GameplayMovementSample(A,500000),true);eq(MineCome.GameplayMovementEnd(A),true);assert(f.position.x>5.9)
end)
test('fresh stationary inventory poses renew lease without movement writes',function()
 local f=fixture();f:begin();f:pose(1,0,1,2,3);f:fire('tick',.001)
 for i=2,21 do eq(f:pose(i,(i-1)*100,1,2,3),true);f:fire('tick',.1)end
 eq(f.writes,0);assert(MineCome._gameplay_movement.active);MineCome.GameplayMovementEnd(A)
end)
test('short lease loss stops in place and old callbacks cannot revive movement',function()
 local f=fixture();f:begin();f:pose(1,0,5,2,3);f:fire('tick',.01)
 local old;for _,e in pairs(f.timers)do if e.alive and e.data.slot=='tick' then old=e.data end end
 f:fire('tick',.401);f:lastReason('source_lease_expired');eq(f.position.x,5);eq(f:activeTimers(),0)
 f:begin(B);local writes=f.writes;eq(MineCome_GameplayMovementTick(old),false);eq(f.writes,writes);MineCome.GameplayMovementEnd(B)
end)
test('replay and out of capture targets terminate before position writes',function()
 for _,args in ipairs({{1,100,1,2,3},{2,100,20,2,3},{2,0,1,2,3},{2,10,9,2,3}})do
  local f=fixture();f:begin();f:pose(1,0,1,2,3);f:fire('tick',.001)
  eq(f:pose(unpack(args)),false);eq(f.writes,0);eq(f:activeTimers(),0)
 end
end)
test('navigation conflicts and explicit hard expiry stop without origin restoration',function()
 local f=fixture();f:begin();f:pose(1,0,5,2,3);f:fire('tick',.01);f.position.x=6
 f:fire('tick',.01);f:lastReason('unexpected_player_navigation');eq(f.position.x,6)
 f=fixture();f:begin(A,1000);f:pose(1,0,5,2,3);f:fire('tick',.01);f:fire('hard',1)
 f:lastReason('session_expired');eq(f.position.x,5);eq(f:activeTimers(),0)
end)
test('owned incoming reaction keeps drift and vertical guards intact',function()
 local f=fixture();f:begin();f:pose(1,0,1,2,3);f:fire('tick',.01)
 MineCome.GameplayCombatIncomingAllowsReaction=function(run,owner,e,id,v)
  eq(run,A);eq(owner,MineCome._gameplay_movement.active);eq(e,player);eq(id,17);eq(v.x,1);return true
 end
 f.velocity.x=1;f:fire('tick',.01);assert(MineCome._gameplay_movement.active);eq(f.writes,0)
 f.velocity.z=6.01;f:fire('tick',.01);f:lastReason('native_input_or_velocity');assert(f.logs[#f.logs]:find('"rejected_motion":',1,true));assert(f.logs[#f.logs]:find('"velocity":{"x":1,"y":0,"z":6.009',1,true))
 f=fixture();f:begin();f:pose(1,0,1,2,3);f:fire('tick',.01)
 MineCome.GameplayCombatIncomingAllowsReaction=function()return true end
 f.velocity.x=1;f.position.x=f.position.x+.351;f:fire('tick',.01);f:lastReason('unexpected_player_navigation')
 f=fixture();f:begin();f:pose(1,0,1,2,3);f:fire('tick',.01)
 MineCome.GameplayCombatIncomingAllowsReaction=function()error('unavailable guard')end
 f.velocity.x=1;f:fire('tick',.01);f:lastReason('native_input_or_velocity')
end)

test('another fallen-body crossing needs both quiet time and confirmed travel',function()
 local f=fixture();assert(f:begin());assert(f:pose(1,0,1,2,3));f:fire('tick',.01)
 local p=MineCome._gameplay_movement.active
 MineCome.GameplayCombatIncomingAllowsReaction=function(run,m,e,id,v,feet)
  eq(m,p);eq(feet.x,f.position.x);eq(feet.y,f.position.y);eq(feet.z,f.position.z)
  m.body_contact=m.body_contact or {at=f.time,last=copy(feet)};return true
 end
 f.velocity.x=1;f:fire('tick',.01);assert(p.body_contact)
 f.velocity.x=0;f:fire('tick',.01);f:fire('tick',.16);assert(p.body_contact)
 f.velocity.x=1;f:fire('tick',.01);eq(p.body_contact.quiet,nil)
 f.velocity.x=0;assert(f:pose(2,200,1.6,2,3));f:fire('tick',.01);f:fire('tick',.10)
 assert(p.body_contact and f.position.x>1.4)
 f:fire('tick',.06);eq(p.body_contact,nil)
end)

test('idle NPC contact expires after sustained quiet even without guest travel',function()
 local f=fixture();assert(f:begin());assert(f:pose(1,0,1,2,3));f:fire('tick',.01)
 local m=MineCome._gameplay_movement.active
 m.body_contact={still=true,at=f.time,last=copy(f.position)}
 for i=2,9 do
  assert(f:pose(i,(i-1)*100,1,2,3));f:fire('tick',.1)
  if i==6 then assert(m.body_contact) end
 end
 eq(m.body_contact,nil)
 f.velocity.y=.31;f:fire('tick',.01);f:lastReason('native_input_or_velocity')
end)

test('only explicit Creative flight permits vanilla sprint flight speed',function()
 local f=fixture();eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,'true'),false);eq(f.serial,0)
 f:begin();f:pose(1,0,1,2,3);f:fire('tick',.001)
 eq(f:pose(2,100,3.2,2,3),false);f:lastReason('source_velocity_invalid')
 f=fixture();eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true),true)
 f:pose(1,0,1,2,3);f:fire('tick',.001);eq(f:pose(2,100,3.2,2,3),true);f:fire('tick',.1)
 eq(f:pose(3,200,6.3,2,3),false);f:lastReason('source_velocity_invalid')
end)

test('flight follows vertical rise hover and landing with normal lease cleanup',function()
 local f=fixture();eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true),true)
 f:pose(1,0,1,2,3);f:fire('tick',.001)
 for i=2,11 do eq(f:pose(i,(i-1)*100,1,2,3+(i-1)*.25),true);f:fire('tick',.1)end
 assert(math.abs(f.position.z-5.5)<.000001)
 for i=12,21 do eq(f:pose(i,(i-1)*100,1,2,5.5),true);f:fire('tick',.1)end
 for i=22,31 do eq(f:pose(i,(i-1)*100,1,2,5.5-(i-21)*.25),true);f:fire('tick',.1)end
 assert(math.abs(f.position.z-3)<.000001);eq(MineCome.GameplayMovementEnd(A),true);eq(f:activeTimers(),0)
end)

test('only explicit gliding admits bounded faster flight and landing restores Creative limit',function()
 local f=fixture();eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true),true)
 eq(f:pose(1,0,1,2,3,nil,nil,.4,true),true);f:fire('tick',.001)
 eq(f:pose(2,100,8,2,3,nil,nil,.4,true),true);f:fire('tick',.1);assert(math.abs(f.position.x-8)<.000001)
 eq(f:pose(3,200,1,2,3,nil,nil,1.62,false),true);f:fire('tick',.1)
 eq(f:pose(4,300,8,2,3,nil,nil,1.62,false),false);f:lastReason('source_velocity_invalid')
 f=fixture();MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true)
 f:pose(1,0,1,2,3,nil,nil,.4,true);f:fire('tick',.001)
 eq(f:pose(2,100,9.6,2,3,nil,nil,.4,true),false);f:lastReason('source_velocity_invalid')
end)

test('gliding metadata rejects wrong types heights and absent flight authority',function()
 for _,v in ipairs({{eye='0.4',glide=true},{eye=false,glide=true},{eye=0/0,glide=true},{eye=math.huge,glide=true},{eye=.349,glide=false},{eye=1.701,glide=false},{eye=.4,glide='true'},{eye=.4,glide=1},{glide=true},{eye=.401,glide=true},{eye=1.62,glide=true},{eye=.4,glide=true,no_flight=true}})do
  local f=fixture();MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,not v.no_flight)
  eq(f:pose(1,0,1,2,3,nil,nil,v.eye,v.glide),false);eq(f.writes,0);eq(f:activeTimers(),0)
 end
 local f=fixture();MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true)
 eq(f:pose(1,0,1,2,3,nil,nil,.4000000059604645,true),true)
 eq(MineCome.GameplayMovementEnd(A),true)
end)
test('native binding failure cleans up and preserves changed world position',function()
 local f=fixture();f:begin();f.write_error=true;f:pose(1,0,5,2,3);f:fire('tick',.01)
 f:lastReason('position_write_failed');eq(f.position.x,5);eq(f:activeTimers(),0)
 f=fixture();f.fail_timer=2;eq(f:begin(),false);eq(f:activeTimers(),0);eq(f.writes,0)
end)
local function aim_fixture(all_distance,terrain_distance)
 local f=fixture();f.rays={};f:begin()
 Physics={RayWorldIntersection=function(origin,direction,maximum,mask,skip,skip2,hits)
  eq(maximum,16);eq(skip,17);eq(skip2,nil)
  assert(math.abs(direction.x^2+direction.y^2+direction.z^2-4.5^2)<.000001)
  f.rays[#f.rays+1]={origin=copy(origin),direction=copy(direction),mask=mask}
  local d=mask==ent_all and all_distance or terrain_distance
  if d and d>=0 then hits[1]={pos={x=origin.x+direction.x*d/4.5,y=origin.y+direction.y*d/4.5,z=origin.z+direction.z*d/4.5},dist=d} end
  -- Bindings may mutate their argument copies; the captured origin is immutable.
  origin.x=999;direction.y=999
  return d and d>=0 and 1 or 0
 end}
 function f:sample(seq)
  eq(MineCome.GameplayMovementSample(A,seq or 1,true),true)
  return self.logs[#self.logs]
 end
 return f
end
test('aim samples use camera origin and normalized direction without native writes',function()
 local f=aim_fixture(2,2);System.GetViewCameraDir=function()return{x=0,y=1.01,z=0}end
 local line=f:sample();assert(line:find('"aim":{"known":true,"distance":2,"terrain_hit":true,"range":4.5}',1,true),line)
 eq(#f.rays,2);eq(f.rays[1].origin.x,1);eq(f.rays[1].origin.z,4.6);eq(f.rays[1].direction.y,4.5)
 assert(line:find('"forward":{"x":0,"y":1,"z":0}',1,true),line);eq(f.writes,0)
 MineCome.GameplayMovementEnd(A)
end)
test('aim distinguishes clear ground and nearer native obstruction',function()
 for _,case in ipairs({{-1,-1,false},{1,2,false},{2,2,true}})do
  local f=aim_fixture(case[1],case[2]);local line=f:sample()
  assert(line:find('"known":true,"distance":'..case[1]..',"terrain_hit":'..tostring(case[3]),1,true),line)
  eq(f.writes,0);MineCome.GameplayMovementEnd(A)
 end
end)
test('uncertain rays never authorize native obstruction bypass',function()
 local faults={
  function(f)Physics=nil end,
  function(f)ent_terrain=2147483648 end,
  function(f)Physics.RayWorldIntersection=function()error('binding unavailable')end end,
  function(f)Physics.RayWorldIntersection=function()return 16 end end,
  function(f)Physics.RayWorldIntersection=function(o,d,n,m,s,s2,h)h[1]={pos={x=20,y=20,z=20},dist=1};return 1 end end,
  function(f)Physics.RayWorldIntersection=function(o,d,n,m,s,s2,h)h[1]={pos=copy(o),dist=0};return 0 end end,
  function(f)local ray=Physics.RayWorldIntersection;Physics.RayWorldIntersection=function(...)f.time=f.time+.2;return ray(...)end end,
  function(f)local ray=Physics.RayWorldIntersection;Physics.RayWorldIntersection=function(...)local count=ray(...);player.id=18;return count end end
 }
 for _,fault in ipairs(faults)do
  local f=aim_fixture(2,2);fault(f);local line=f:sample()
  assert(line:find('"aim":{"known":false,"distance":-1,"terrain_hit":false',1,true),line);eq(f.writes,0)
 end
 local f=aim_fixture(2,1);local line=f:sample();assert(line:find('"known":false',1,true),line)
end)
local function wall_fixture()
 local f=aim_fixture();ent_static=2
 local function surface()return {dist=2,normal={x=0,y=-1,z=0}}end
 f.all=surface();f.wall=surface()
 f.hits={[ent_all]={f.all},[ent_terrain]={},[ent_static]={f.wall}}
 Physics.RayWorldIntersection=function(o,d,max,mask,skip,skip2,hits)
  eq(max,16);eq(skip,17);eq(skip2,nil);eq(o.x,1);eq(o.y,2);eq(o.z,4.6)
  assert(math.abs(d.x^2+d.y^2+d.z^2-4.5^2)<.000001)
  f.rays[#f.rays+1]=mask
  for i,h in ipairs(f.hits[mask])do
   hits[i]={dist=h.dist,entity=h.entity,normal=h.normal,pos={x=o.x+d.x*h.dist/4.5+(h.offset or 0),y=o.y+d.y*h.dist/4.5,z=o.z+d.z*h.dist/4.5}}
  end
  o.x=999;d.y=999
  if f.after then return f.after(mask,hits)end
  return #hits
 end
 function f:check_wall(expected,rays)
  local line=self:sample()
  if expected then assert(line:find('"range":4.5,"wall_normal":'..expected..'}',1,true),line)
  else assert(not line:find('wall_normal',1,true),line)end
  eq(#self.rays,rays);eq(self.rays[1],ent_all);eq(self.rays[2],ent_terrain)
  if rays==3 then eq(self.rays[3],2)end
  eq(self.writes,0);return line
 end
 return f
end
test('only matching static and nearest contacts publish a native wall normal',function()
 for _,d in ipairs({.1,2,4.5})do
  local f=wall_fixture();f.all.dist=d;f.wall.dist=d
  System.GetViewCameraDir=function()return{x=0,y=1.01,z=0}end
  f:check_wall('{"x":0,"y":-1,"z":0}',3)
 end
 local f=wall_fixture()
 System.GetViewCameraDir=function()return{x=-1,y=0,z=0}end
 f.all.normal={x=1,y=0,z=0};f.wall.normal=copy(f.all.normal);f.wall.dist=2.003
 table.insert(f.hits[ent_all],1,{dist=3,entity={id=9}})
 table.insert(f.hits[ent_static],1,{dist=4});f.hits[ent_terrain]={{dist=3.5}}
 local line=f:check_wall('{"x":1,"y":0,"z":0}',3)
 assert(line:find('"known":true,"distance":2,"terrain_hit":false',1,true),line)
end)
test('clear, terrain, actor, unsuitable and ambiguous contacts skip the static ray',function()
 for _,fault in ipairs({
  function(f)f.hits[ent_all]={}end,
  function(f)f.hits[ent_terrain]={{dist=2}}end,
  function(f)f.hits[ent_terrain]={{dist=2.02}}end,
  function(f)f.hits[ent_terrain]={{dist=1.97}}end,
  function(f)f.hits[ent_terrain]={{dist=1}}end,
  function(f)f.all.dist=.099 end,
  function(f)f.all.entity=false end,
  function(f)f.hits[ent_all][2]={dist=1,entity={id=11},normal=f.all.normal}end,
  function(f)f.hits[ent_all][2]={dist=2.005,normal=f.all.normal}end,
  function(f)f.all.normal=nil end,
  function(f)f.all.normal={x=0,y=-1.001,z=0}end,
  function(f)f.all.normal={x=0,y=-1,z=0/0}end,
  function(f)f.all.normal={x=0,y=1,z=0}end,
  function(f)f.all.normal={x=-math.sqrt(1-.14^2),y=-.14,z=0}end,
  function(f)f.all.normal={x=0,y=-math.sqrt(1-.201^2),z=.201}end,
  function(f)f.all.normal={x=.4,y=-math.sqrt(.84),z=0}end,
  function(f)f.after=function(mask,h)if mask==ent_all then h[20]=h[1]end;return mask==ent_all and 1 or 0 end end,
  function(f)f.after=function(mask,h)if mask==ent_terrain then h[0]={}end;return #h end end
 })do local f=wall_fixture();fault(f);f:check_wall(nil,2)end
 for _,mask in ipairs({false,0,1,3,15,16,2.5,math.huge})do
  local f=wall_fixture();ent_static=mask;f:check_wall(nil,2)
 end
end)
test('static mismatch, malformed rays, stale time or changed ownership preserve the obstruction',function()
 for _,fault in ipairs({
  function(f,h)h[1]=nil;return 0 end,
  function(f,h)h[1].entity={id=11}end,
  function(f,h)h[1].normal={x=.02,y=-math.sqrt(1-.02^2),z=0}end,
  function(f,h)h[1].normal.y=-.999 end,
  function(f,h)h[1].normal={x=0,y=-1}end,
  function(f,h)h[1].dist=1.98;h[1].pos.y=3.98 end,
  function(f,h)h[1].dist=2.02;h[1].pos.y=4.02 end,
  function(f,h)h[1].pos.x=.991 end,
  function(f,h)h[2]=h[1];return 2 end,
  function(f,h)h[18]=h[1]end,
  function(f,h)h.extra=true end,
  function(f,h)return 16 end,
  function(f,h)return 2 end,
  function(f,h)return .5 end,
  function(f,h)error('static unavailable')end,
  function(f,h)f.time=f.time+.251 end,
  function(f,h)f.time=f.time-.001 end,
  function(f,h)player.id=31 end,
  function(f,h)player={id=17}end,
  function(f,h)ent_static=4 end
 })do
  local f=wall_fixture();f.all.offset=.009
  f.after=function(mask,h)if mask==ent_static then return fault(f,h) or 1 end;return #h end
  local line=f:check_wall(nil,3)
  assert(line:find('"aim":{"known":true,"distance":2,"terrain_hit":false,"range":4.5}',1,true),line)
 end
end)
local function perspective_fixture()
 local f=fixture();f.look={x=0,y=1,z=0};f.camera_writes=0;f.resets=0;f.clip_rays=0;f.body_draws={};f.body_visible=true
 player.IsSlotValid=function(_,slot)eq(slot,0);return true end;player.IsSlotCharacter=player.IsSlotValid;player.IsHidden=function()return false end
 player.DrawSlot=function(_,slot,enabled)
  eq(slot,0);f.body_draws[#f.body_draws+1]=enabled;f.body_visible=enabled==1
  if enabled==0 and f.body_hide_error then error('partial body hide')end
  if enabled==1 and f.body_restore_error then return false end
 end
 local function eye()return{x=f.position.x,y=f.position.y,z=f.position.z+1.6}end
 player.actor.GetHeadPos=eye;player.actor.GetHeadDir=function()return copy(f.look)end
 System.GetViewCameraPos=function()return f.camera and copy(f.camera.position) or eye()end
 System.GetViewCameraDir=function()return f.camera and copy(f.camera.direction) or copy(f.look)end
 System.GetViewCameraUpDir=function()
  local d=System.GetViewCameraDir();local u={x=-d.x*d.z,y=-d.y*d.z,z=1-d.z*d.z};local n=math.sqrt(u.x*u.x+u.y*u.y+u.z*u.z)
  return{x=u.x/n,y=u.y/n,z=u.z/n}
 end
 CryAction={SetViewCamera=function(position,direction)
  eq(f.callback,true);f.camera_writes=f.camera_writes+1
  if not f.drop_camera then f.pending_camera={position=copy(position),direction={x=direction[1],y=direction[2],z=direction[3]}} end
  if f.camera_error then error('partial camera write')end
 end,ResetToNormalCamera=function()
  f.resets=f.resets+1;if f.reset_errors and f.resets<=f.reset_errors then error('reset error')end
  f.pending_camera=false
 end}
 Physics={RayWorldIntersection=function(o,d,n,mask,skip,skip2,hits)
  eq(n,16);eq(skip,17);eq(skip2,nil);local length=math.sqrt(d.x*d.x+d.y*d.y+d.z*d.z)
  if math.abs(length-2.5)<.00001 then
   f.clip_rays=f.clip_rays+1;if f.bad_clip then error('clip unavailable')end
   local distance=f.clip_distance
   if distance then hits[1]={pos={x=o.x+d.x*distance/length,y=o.y+d.y*distance/length,z=o.z+d.z*distance/length},dist=distance};return 1 end
  else f.last_aim={origin=copy(o),direction=copy(d)} end
  return 0
 end}
 function f:beginPerspective(flight)
  local ok,why=MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,flight==true,true)
  if ok then eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,''),true) end
  return ok,why
 end
 function f:finishPerspective()MineCome.GameplayMovementEnd(A);for i=1,3 do if MineCome._gameplay_movement.active then self:fire('cleanup',.05)end end;eq(self:activeTimers(),0)end
 return f
end
test('a single duplicate 20 Hz observation can precede two integrated sprint steps',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,1.62,false),true);f:fire('tick',.01)
 eq(f:pose(2,50,1,2,3,0,1,1.62,false),true);f:fire('tick',.05)
 eq(f:pose(3,100,3.17,2,3,0,1,1.62,false),true);f:fire('tick',.05)
 eq(MineCome._gameplay_movement.active.batched_steps,1)
 -- Consumed time cannot grant another double move.
 eq(f:pose(4,150,5.34,2,3,0,1,1.62,false),false);f:lastReason('source_velocity_invalid')
end)
test('recorded eastbound sprint accepts delayed catch-up once',function()
 -- Host 2026-12-27 17:59:08 poses 446..449. The late packet arrived one
 -- observation after the duplicate, covering 3.255 m over 153 ms.
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 for i,sample in ipairs({{0,1},{50,1},{103,2.085},{153,4.255}})do
  eq(f:pose(i,sample[1],sample[2],2,3,0,1,1.62,false),true);f:fire('tick',.05)
 end
 eq(MineCome._gameplay_movement.active.batched_steps,1)
 eq(f:pose(5,203,6.425,2,3,0,1,1.62,false),false);f:lastReason('source_velocity_invalid')
end)
test('one coalesced pose preserves a preceding spare tick through the next batch',function()
 -- Real Creative sprint 1282, 1283, 1285 and 1286. A duplicate was
 -- followed by two two-step batches, with 1284 already overwritten.
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 for _,v in ipairs({{1282,68577,1},{1283,68630,1},{1285,68730,3.17684},{1286,68783,5.35384}})do
  eq(f:pose(v[1],v[2],v[3],2,3,0,1,1.62,false),true);f:fire('tick',.05)
 end
 eq(MineCome._gameplay_movement.active.batched_steps,1)
 eq(f:pose(1287,68833,7.53084,2,3,0,1,1.62,false),false);f:lastReason('source_velocity_invalid')
end)
test('a missing pose during steady Creative flight can spend one saved tick once',function()
 -- Recorded 2026-12-30. Origin translated to fit the fixture. Pose 1512
 -- repeated and 1520 was overwritten. 1521 contains three steps in 109 ms.
 local trace={
  {1509,82654.194,-5.94939904,2.60171384,3.35319063},
  {1510,82704.65,-4.86051109,2.6015729,3.35319063},
  {1511,82753.531,-3.77162315,2.60143197,3.35319063},
  {1512,82803.751,-3.77162315,2.60143197,3.35319063},
  {1513,82858.793,-2.6827352,2.60129103,3.35319063},
  {1514,82902.67,-1.59384726,2.6011501,3.35319063},
  {1515,82953.812,-0.50495931,2.60100916,3.35319063},
  {1516,83002.677,0.58392863,2.60086823,3.35319063},
  {1517,83062.147,1.67281658,2.60072729,3.35319063},
  {1518,83106.268,2.76170453,2.60058636,3.35319063},
  {1519,83154.814,3.85059247,2.60044543,3.35319063},
  {1521,83263.69,7.11725631,2.60002262,3.35319063}
 }
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 for _,v in ipairs(trace)do
  eq(f:pose(v[1],v[2],v[3],v[4],v[5],0,1,1.62,false),true)
  f:fire('tick',.05)
 end
 local p=MineCome._gameplay_movement.active
 eq(p.batched_steps,1);eq(p.latest.spare,0)
 eq(f:pose(1522,83313.69,9.29,2.60,3.35319,0,1,1.62,false),false);f:lastReason('source_velocity_invalid')
end)
test('a coalesced flight cannot spend idle, missing, turning or overspeed movement',function()
 for _,v in ipairs({
  -- No prior spare time, stationary predecessor, no gap, two gaps, a
  -- turn, ascent, over three ticks, a mode change and a short prior burst.
  {2.09,3.18,5,6.45,2,3,0}, {1,1,5,4.27,2,3,0}, {1,2.09,4,5.36,2,3,0},
  {1,2.09,6,5.36,2,3,0}, {1,2.09,5,2.09,5.27,3,0}, {1,2.09,5,4.7,2,4.95,0},
  {1,2.09,5,5.8,2,3,0}, {1,2.09,5,5.36,2,3,1}, {1,1.5,5,4.77,2,3,0}
 })do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  for i,x in ipairs({1,v[1],v[2]})do
   eq(f:pose(i,(i-1)*50,x,2,3,0,1,1.62,false),true);f:fire('tick',.05)
  end
  eq(f:pose(v[3],200,v[4],v[5],v[6],v[7],1,1.62,false),false);f:lastReason('source_velocity_invalid')
 end
end)
test('a skipped sequence neither widens a long gap nor supplies an unearned tick',function()
 for _,q in ipairs({{2,50,2.09,4,150,5.10},{2,50,1,4,241,6.10},{2,50,1,3,150,4.01}})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
  eq(f:pose(q[1],q[2],q[3],2,3,0),true);f:fire('tick',.05)
  eq(f:pose(q[4],q[5],q[6],2,3,0),false);f:lastReason('source_velocity_invalid')
 end
end)
test('cadence credit cannot accumulate over an idle interval or allow a teleport',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
 eq(f:pose(2,180,1,2,3,0),true);f:fire('tick',.18)
 eq(f:pose(3,230,4,2,3,0),false);f:lastReason('source_velocity_invalid')
end)
test('a short sample after a longer one keeps the measured speed envelope',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
 eq(f:pose(2,80,2.08,2,3,0),true);f:fire('tick',.08)
 eq(f:pose(3,100,3.16,2,3,0),true);f:fire('tick',.02)
 eq(f:pose(4,120,4.24,2,3,0),false);f:lastReason('source_velocity_invalid')
end)
local function spin(seq,ms,x,eye)
 return MineCome.GameplayMovementPose(A,seq,ms,x,2,3,0,1,nil,nil,nil,nil,nil,eye,false,nil,nil,true)
end
test('scenery mode is read-only and bound to one fresh pose and the actual player',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local mode=MineCome.GameplayMovementSceneryMode
 eq(mode(A,player,17,f.position),nil)
 eq(spin(1,0,1,.4),true);eq(mode(A,player,17,f.position),false)
 eq(f:pose(2,50,2,2,3,0,1,.4,true),true)
 local p=MineCome._gameplay_movement.active
 local glide,current=mode(A,player,17,f.position)
 eq(glide,true);eq(current(f.position),true);eq(f.writes,0)
 eq(mode(B,player,17,f.position),nil);eq(mode(A,{id=17},17,f.position),nil)
 eq(mode(A,player,18,f.position),nil);eq(mode(A,player,17,{x=2,y=2,z=3}),nil)
 eq(f:pose(3,100,3,2,3,0,1,.4,true),true);eq(current(f.position),false)
 local _,latest=mode(A,player,17,f.position)
 local t=p.latest.received;f.time=t+.399;eq(latest(f.position),true)
 f.time=t+.401;eq(latest(f.position),false);eq(mode(A,player,17,f.position),nil)
 eq(p.latest.received,t);eq(p.last_clock,t);eq(f.writes,0);f:finishPerspective()
end)
test('movement identity, clock, relocation and stop invalidate in-flight scenery reads',function()
 for _,change in ipairs({'player','clock','deadline','lifecycle','stop'})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  eq(f:pose(1,0,1,2,3,0,1,.4,true),true)
  local mode=MineCome.GameplayMovementSceneryMode;local owner=player
  local glide,current=mode(A,owner,17,f.position);eq(glide,true)
  if change=='player' then player={id=17}
  elseif change=='clock' then f.time=f.time-.001
  elseif change=='deadline' then MineCome._gameplay_movement.active.deadline=f.time
  elseif change=='lifecycle' then eq(MineCome.GameplayMovementPose(A,2,50,1,2,3,0,1,'dead',1),true)
  else f:finishPerspective() end
  eq(current(f.position),false);eq(mode(A,owner,17,f.position),nil)
  player=owner;if change~='stop' then f:finishPerspective()end
 end
end)
test('terrain and movement share confirmed glide during interpolation and discard a superseded scan',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,1.62,false),true);f:fire('tick',.01)
 ent_static=2;dofile((MINECOME_MODULE_PATH:gsub('movement_session%.lua$','terrain_session.lua')))
 eq(MineCome.GameplayTerrainBegin(A,86400000,1,2,3,1),true)
 eq(f:pose(2,50,3,2,3,0,1,.4,true),true)
 f:fire(nil,.1)
 local first=f.raw_logs[#f.raw_logs]
 assert(first:find('"glide":true',1,true) and first:find('"center":{"x":1,"y":2,"z":3}',1,true))
 eq(f:pose(3,100,3,2,3,0,1,1.62,false),true)
 local logs=#f.raw_logs;local trace=Physics.RayWorldIntersection
 Physics.RayWorldIntersection=function(...)
  Physics.RayWorldIntersection=trace
  eq(f:pose(4,150,3,2,3,0,1,1.62,false),true)
  return trace(...)
 end
 f:fire(nil,.1);eq(#f.raw_logs,logs)
 f:fire(nil,.1);eq(#f.raw_logs,logs+1)
 assert(f.raw_logs[#f.raw_logs]:find('"sample":2,',1,true) and not f.raw_logs[#f.raw_logs]:find('glide',1,true))
 eq(MineCome.GameplayTerrainEnd(A),true);f:finishPerspective()
end)
test('glide scans change ray altitude with descent and never move the player',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true)
 ent_static=2;dofile((MINECOME_MODULE_PATH:gsub('movement_session%.lua$','terrain_session.lua')))
 eq(MineCome.GameplayTerrainBegin(A,86400000,1,2,3,1),true)
 eq(f:pose(2,50,1.25,2,2.875,0,1,.4,true),true)
 local slide,current,z=MineCome.GameplayMovementSceneryMode(A,player,17,f.position)
 eq(slide,true);eq(z,2.5);eq(current(f.position),true)
 f:fire(nil,.1)
 assert(f.raw_logs[#f.raw_logs]:find('"center":{"x":1,"y":2,"z":2.5}',1,true))
 eq(f.position.z,3);eq(f.writes,0)
 eq(f:pose(3,100,1.5,2,2.0,0,1,.4,true),true)
 local _,_,clamped=MineCome.GameplayMovementSceneryMode(A,player,17,f.position)
 eq(clamped,.5);eq(f.writes,0)
 eq(f:pose(4,150,1.75,2,1,0,1,.4,true),true)
 eq(MineCome.GameplayMovementSceneryMode(A,player,17,f.position),nil)
 eq(MineCome.GameplayTerrainEnd(A),true);f:finishPerspective()
end)
test('test-only cadence sampler tracks owned motion without writing or crossing sessions',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 dofile((MINECOME_MODULE_PATH:gsub('movement_session%.lua$','cadence_fixture.lua')))
 eq(MineCome.GameplayMeasureFrames(B,false),false)
 eq(MineCome.GameplayMeasureFrames(A,false),true)
 eq(MineCome.GameplayMeasureFrames(A,false),false)
 local function sample()
  local item
  for _,e in pairs(f.timers)do if e.alive and e.name=='MineCome_FrameSampler'then item=e;break end end
  assert(item);item.alive=false
  local writes=f.writes
  MineCome_FrameSampler(item.data)
  MineCome_FrameSampler(item.data)
  eq(f.writes,writes)
 end
 for i=0,23 do
  eq(f:pose(i+1,50*i,1+i*.2,2,3,0,1,1.62,false),true)
  f:fire('tick',.05);sample()
 end
 MineCome.GameplayMovementEnd(A);sample()
 local pages=0
 for _,line in ipairs(f.raw_logs)do
  if line:match('^%[MineComeFrameSample%]')then
   pages=pages+1;assert(line:find('"run":"'..A..'"',1,true));assert(#line<4000)
  end
 end
 eq(pages,2);eq(f:activeTimers(),0)
end)
test('combat glide eyes use only the two recent accepted positions, never predicted terrain',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true);f:fire('tick',.02)
 local a=MineCome.GameplayMovementCombatView(A)
 eq(a.glide_eye.x,1);eq(a.glide_eye.z,3.4);eq(a.previous_glide_eye,nil)
 eq(f:pose(2,50,2.5,2,3,0,1,.4,true),true)
 local b=MineCome.GameplayMovementCombatView(A)
 eq(b.glide_eye.x,2.5);eq(b.previous_glide_eye.x,1);eq(b.origin.x,1);eq(b.glide_stride,true)
 b.glide_eye.x=10;eq(MineCome.GameplayMovementCombatView(A).glide_eye.x,2.5)
 f:fire('tick',.11)
 eq(MineCome.GameplayMovementCombatView(A).glide_eye,nil)
 eq(f:pose(3,100,3,2,3,0,1,.4,true),true)
 eq(MineCome.GameplayMovementCombatView(A).previous_glide_eye,nil)
 eq(f:pose(4,150,3,2,3,0,1,1.62,false),true);f:fire('tick',.02)
 eq(MineCome.GameplayMovementCombatView(A).glide_eye,nil)
 f:finishPerspective()
end)
test('Riptide accepts standing launch, low spin and one boosted exit without gliding',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,1.62,false),true);f:fire('tick',.01)
 eq(spin(2,50,5,1.62),true);f:fire('tick',.11);eq(f.position.x,5)
 eq(spin(3,100,1,.4),true);f:fire('tick',.11);eq(f.position.x,1)
 local p=MineCome._gameplay_movement.active
 eq(p.latest.riptide,true);eq(p.latest.gliding,false);eq(p.latest.falling,false)
 eq(MineCome.GameplayMovementCombatView(A).origin.z,3.4)
 eq(spin(4,150,1.2,1.27),true);eq(p.segment.reserve,nil);f:fire('tick',.11)
 eq(f:pose(5,200,5.2,2,3,0,1,1.62,false),true);eq(p.latest.riptide,false);f:fire('tick',.11)
 local ok,why=f:pose(6,250,1.2,2,3,0,1,1.62,false)
 eq(ok,false);eq(why,'source_velocity_invalid');eq(f.position.x,5.2)
end)
test('Riptide requires an explicit active gameplay profile and excludes other pose flags',function()
 for _,v in ipairs({{flag=false},{flag=1},{flag='true'},{glide=true},{missing_glide=true},{missing_eye=true},
   {eye=.34},{eye=1.71},{fall=true},{fall=false},{life='dead'},{solo=1},{no_flight=true},{diagnostic=true}})do
  local f=perspective_fixture()
  if v.diagnostic then eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true),true)
  else eq(f:beginPerspective(not v.no_flight),true)end
  local marker,glide,eye,mode,generation=true,v.glide or false,v.eye or .4,0,1
  if v.flag~=nil then marker=v.flag end
  if v.missing_glide then glide=nil end
  if v.missing_eye then eye=nil end
  if v.diagnostic then mode=nil;generation=nil end
  eq(MineCome.GameplayMovementPose(A,1,0,1,2,3,mode,generation,v.life,v.life and 1,nil,nil,nil,eye,glide,v.fall,v.solo,marker),false)
  eq(f.writes,0);eq(f:activeTimers(),0)
 end
 local f=perspective_fixture();eq(f:beginPerspective(true),true);eq(spin(1,0,1,1.62),true)
 eq(MineCome.GameplayMovementPose(A,2,50,1,2,3,0,1,'depart',1),false);f:lastReason('travel_pose_invalid')
end)
test('Riptide speed is bounded and spare ticks cannot cross launch, glide or exit',function()
 for _,pair in ipairs({{'ground','spin'},{'spin','ground'},{'glide','spin'},{'spin','glide'}})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local function pose(kind,seq,x)
   if kind=='spin'then return spin(seq,(seq-1)*50,x,.4)end
   return f:pose(seq,(seq-1)*50,x,2,3,0,1,kind=='glide' and .4 or 1.62,kind=='glide')
  end
  eq(pose(pair[1],1,1),true);eq(pose(pair[1],2,1),true)
  eq(MineCome._gameplay_movement.active.latest.spare,50)
  eq(pose(pair[2],3,5.51),false);f:lastReason('source_velocity_invalid')
 end
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0),true);eq(spin(2,50,1,1.62),true)
 eq(MineCome._gameplay_movement.active.latest.spare,0)
 eq(spin(3,100,1,.4),true);eq(spin(4,150,8,.4),true)
 eq(spin(5,200,1,.4),false);f:lastReason('source_velocity_invalid')
end)
test('one Riptide contact can use a recent marked origin after a later ordinary pose',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local take=MineCome.GameplayMovementTakeRiptide;local origin={x=1.09,y=2,z=3}
 eq(f:pose(1,0,1,2,3,0),true);eq(take(A,player,17,origin),nil)
 eq(spin(2,50,1,1.62),true);eq(spin(3,100,3,.4),true)
 eq(f:pose(4,150,4,2,3,0),true);f.time=f.time+.25
 eq(take(B,player,17,origin),nil);eq(take(A,{id=17},17,origin),nil);eq(take(A,player,18,origin),nil)
 eq(take(A,player,17,{x=1.101,y=2,z=3}),nil)
 local valid=take(A,player,17,origin);eq(valid(),true)
 eq(take(A,player,17,{x=3,y=2,z=3}),nil)
 eq(spin(5,200,4,1.62),true);eq(valid(),false)
 local next_valid=take(A,player,17,{x=4,y=2,z=3});eq(next_valid(),true)
 eq(spin(6,250,5,.4),true);eq(take(A,player,17,{x=5,y=2,z=3}),nil)
 f:finishPerspective();eq(next_valid(),false);eq(MineCome._gameplay_movement.last.spin,nil)
end)
test('stale, unsafe and lifecycle-cleared Riptide origins never authorize contact',function()
 for _,fault in ipairs({'expired','during','unsafe','dead'})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true);eq(spin(1,0,1,.4),true)
  local function take()return MineCome.GameplayMovementTakeRiptide(A,player,17,{x=1,y=2,z=3})end
  if fault=='expired'then f.time=f.time+.301
  elseif fault=='during'then local valid=take();f.time=f.time+.301;eq(valid(),false)
  elseif fault=='unsafe'then f.velocity.x=3
  else eq(MineCome.GameplayMovementPose(A,2,50,1,2,3,0,1,'dead',1),true);eq(MineCome._gameplay_movement.active.spin,nil)end
  eq(take(),nil);f:finishPerspective()
 end
end)
test('fast vanilla gravity is vertical and only applies to an identified fall or its landing',function()
 local function falling(seq,x,z,flag,glide)
  return MineCome.GameplayMovementPose(A,seq,50*(seq-1),x,2,z,0,1,nil,nil,nil,nil,nil,glide and .4 or 1.62,glide or false,flag)
 end
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(falling(1,1,9,true),true);f:fire('tick',.01)
 eq(falling(2,1.5,5.08,true),true);f:fire('tick',.05)
 eq(falling(3,2,1.16,nil),true);f:fire('tick',.05)
 eq(falling(4,2,-2.76,nil),false);f:lastReason('source_velocity_invalid')
 for _,values in ipairs({{4,2},{1,6},{1,-2}})do
  f=perspective_fixture();eq(f:beginPerspective(true),true)
  eq(falling(1,1,3,true),true);f:fire('tick',.01)
  eq(falling(2,values[1],values[2],true),false);f:lastReason('source_velocity_invalid')
 end
 f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(falling(1,1,9,true),true);f:fire('tick',.01)
 eq(MineCome.GameplayMovementPose(A,2,50,1,2,5,0,1,'dead',1,nil,nil,nil,1.62,false),false)
 f:lastReason('source_velocity_invalid')
 for _,flag in ipairs({'true',1,true})do
  f=perspective_fixture();eq(f:beginPerspective(true),true)
  eq(falling(1,1,3,flag,flag==true),false);f:lastReason('falling_mode_invalid')
 end
end)
test('compact movement batch keeps rejection identity and sanitization',function()
 local f=fixture();f:begin()
 local n=#f.logs
 MineCome.GameplayMovementCheck(A,f:pose(1,0,1,2,3))
 MineCome.GameplayMovementCheck('bad',false,'inactive')
 eq(#f.logs,n)
 MineCome.GameplayMovementCheck(A,MineCome.GameplayMovementSample(A,0,true))
 eq(f.logs[n+1],'[MineComeGameplayMovement] {"schema":1,"run":"'..A..'","event":"rejected","result":"view_sequence_invalid"}')
 MineCome.GameplayMovementCheck(A,false,'bad"input')
 assert(f.logs[n+2]:find('"result":"invalid_reason"',1,true))
 MineCome.GameplayMovementEnd(A)
end)
test('native first person keeps one safety read and verifies every position write',function()
 local f=perspective_fixture();eq(f:beginPerspective(),true)
 local reads=0
 System.GetViewCameraFov=function()reads=reads+1;return 1 end
 eq(f:pose(1,0,2,2,3,0),true)
 reads=0;f:fire('tick',.01);eq(reads,2);eq(f.writes,1)
 reads=0;f:fire('tick',.01);eq(reads,1);eq(f.writes,1)
 eq(MineCome.GameplayMovementSample(A,1,true),true)
 eq(reads,2);eq(f.camera_writes,0)
 f:finishPerspective()
end)
test('every unsafe, unavailable or malformed player flag rejects movement',function()
 for _,pair in ipairs({{'actor','IsDead'},{'actor','IsUnconscious'},{'player','IsSitting'},{'player','IsLaying'},{'human','IsMounted'}})do
  for _,bad in ipairs({false,function()return true end,function()return 0 end,function()error('failed')end})do
   local f=perspective_fixture();eq(f:beginPerspective(),true)
   eq(f:pose(1,0,2,2,3,0),true)
   player[pair[1]][pair[2]]=bad or nil
   f:fire('tick',.01);f:lastReason('unsafe_player_state');eq(f.writes,0)
  end
 end
end)
test('the first confirmed short stride starts even on the same engine clock',function()
 local f=perspective_fixture();f:beginPerspective(true);f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 eq(f:pose(2,45,1.098,2,3,0),true);eq(f.position.x,1)
 f:fire('tick',0);assert(f.position.x>1.012 and f.position.x<1.04)
 for i=1,5 do f:fire('tick',.01);assert(f.position.x<=1.098)end
 eq(f.position.x,1.098);f:finishPerspective()
end)
test('normal 20 Hz walk follows on every 100 Hz tick without predicting past the guest',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 local last=1;local lag,max_step,min_step=0,0,1
 for i=1,30 do
  local x=1+i*.2
  -- The command and next timer can fall in the same game frame.
  f.time=f.time+.01
  eq(f:pose(i+1,50*i,x,2,3,0),true)
  for j=1,5 do
   f:fire('tick',j==1 and 0 or .01)
   local dx=f.position.x-last
   assert(dx>0 and f.position.x<=x)
   if i>5 then max_step=math.max(max_step,dx);min_step=math.min(min_step,dx) end
   last=f.position.x
  end
  lag=math.max(lag,x-last)
 end
 assert(lag<.02 and max_step-min_step<.001)
 print(string.format('WALK_FOLLOW max_gap_at_50ms=%.5f step_spread=%.5f',lag,max_step-min_step))
 -- A stationary heartbeat must allow the final short segment to finish.
 eq(f:pose(32,1550,7,2,3,0),true);f:fire('tick',.02);eq(f.position.x,7)
 local writes=f.writes;f:fire('tick',.02);eq(f.writes,writes)
 f:finishPerspective()
end)
test('steady source steps do not freeze at the packet boundary across frame rates',function()
 for _,fps in ipairs({60,100,120})do
  for _,jitter in ipairs({false,true})do
   local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
   local launch=f.time;local next_index=1
   local last,confirmed=1,1;local sum,square,n=0,0,0
   for i=1,math.floor(fps*1.45)do
    local now=i/fps;f.time=launch+now
    local delay=jitter and (next_index%2)*.012 or 0
    if now+1e-7>=(next_index-1)*.05+delay then
     confirmed=1+.2*next_index
     eq(f:pose(next_index+1,50*next_index,confirmed,2,3,0),true)
     next_index=next_index+1
    end
    f:fire('tick',0)
    local dx=f.position.x-last
    assert(f.position.x<=confirmed and dx>=0)
    if i>.3*fps then
     assert(dx>.0001 and dx<1.35*4/fps)
     n=n+1;sum=sum+dx;square=square+dx*dx
    end
    last=f.position.x
   end
   local spread=math.sqrt(math.max(0,square/n-(sum/n)^2))
   assert(spread<(jitter and .013 or .002))
   print(string.format('WALK_PACING fps=%d jitter=%s frames=%d step_sd_m=%.5f',fps,tostring(jitter),n,spread))
   f:finishPerspective()
  end
 end
end)
test('uneven arrivals, reversal and a stalled tick stay between confirmed endpoints',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01)
 for i,dt in ipairs({.024,.072,.046,.064,.031,.099,.14}) do
  local x=i%2==1 and 1.2 or .9;local a=f.position.x
  f.time=f.time+dt
  eq(f:pose(i+1,50*i,x,2,3,1),true);f:fire('tick',0)
  local fraction=(f.position.x-a)/(x-a)
  assert(fraction>0 and fraction<=.25)
  f:fire('tick',.01)
  assert(f.position.x>=math.min(a,x) and f.position.x<=math.max(a,x))
 end
 f:fire('tick',.11);eq(f.position.x,1.2);f:finishPerspective()
end)
local evidence_suffix='/runtime/evidence/gameplay-kcd-20261214-112233-'..A
local view_dir='D:/Projects (x86)/Mine.Come-v1_2'..evidence_suffix
local function first_step(follow)
 local f=perspective_fixture();local samples={}
 CryAction.SaveXML=function(_,_,payload)samples[#samples+1]=payload.sample;return true end
 eq(f:beginPerspective(true),true)
 eq(MineCome.GameplayMovementViewChannel(A,view_dir,nil,follow),true)
 eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
 eq(f:pose(2,50,1,2,3,0),true);f:fire('tick',.05)
 eq(f:pose(3,100,1,2,3,0),true);f:fire('tick',.05)
 eq(MineCome.GameplayMovementSample(A,1,true),true);eq(#samples,1)
 return f,samples
end
local function cart_pose(seq,x,mounted,falling,z)
 return MineCome.GameplayMovementPose(A,seq,(seq-1)*50,x,2,z or 3,0,1,nil,nil,nil,nil,nil,1.62,false,falling,nil,nil,mounted)
end
local function horse_pose(seq,x,z)
 return MineCome.GameplayMovementPose(A,seq,(seq-1)*50,x,2,z or 3,0,1,nil,nil,nil,nil,nil,1.62,false,nil,nil,nil,nil,true)
end
local function boat_pose(seq,x,z)
 return MineCome.GameplayMovementPose(A,seq,(seq-1)*50,x,2,z or 3,0,1,nil,nil,nil,nil,nil,1.62,false,nil,nil,nil,nil,nil,true)
end
test('a boat uses the cart boarding and dismount limits without walk lead or borrowed speed',function()
 local f=first_step();local p=MineCome._gameplay_movement.active
 eq(p.latest.spare,50);eq(boat_pose(4,6.6),true);eq(p.latest.spare,0)
 eq(p.latest.boat,true);eq(p.latest.minecart,false);eq(p.latest.horse,false)
 f:fire('tick',.11);eq(f.position.x,6.6)
 eq(boat_pose(5,6.6),true);eq(boat_pose(6,6.7),true)
 eq(p.segment.leading,nil);eq(p.segment.reserve,nil);eq(p.segment.descend,false)
 f:fire('tick',.11);eq(f.position.x,6.7)
 eq(boat_pose(7,6.7),true);eq(p.latest.spare,50)
 eq(cart_pose(8,6.7,nil,true,-.1),true);eq(p.latest.boat,false);eq(p.latest.spare,0)
 eq(cart_pose(9,4.99,nil,false,-.1),false);f:lastReason('source_velocity_invalid')
 for _,edge in ipairs({'board','row','up','down','exit'})do
  f=first_step()
  if edge=='board' then eq(boat_pose(4,6.601),false)
  else
   eq(boat_pose(4,1),true)
   if edge=='row' then eq(boat_pose(5,2.701),false)
   elseif edge=='up' then eq(boat_pose(5,1,4.701),false)
   elseif edge=='down' then eq(boat_pose(5,1,-.92),false)
   else eq(cart_pose(5,1,nil,true,-.101),false)end
  end
  f:lastReason('source_velocity_invalid');eq(f:activeTimers(),0)
 end
end)
test('horse boarding, holding and dismounting cannot transfer time or start a walk',function()
 local f,samples=first_step();local p=MineCome._gameplay_movement.active
 eq(p.latest.spare,50);eq(horse_pose(4,7.55),true);eq(p.latest.spare,0)
 eq(p.latest.horse,true);eq(p.latest.minecart,false);eq(p.segment.leading,nil)
 local boarding=p.segment;f:fire('tick',.05)
 eq(horse_pose(5,7.55),true);eq(p.segment,boarding);f:fire('tick',.06);eq(f.position.x,7.55)
 eq(horse_pose(6,7.65),true);eq(p.segment.leading,nil);eq(p.segment.reserve,nil)
 local writes=f.writes;eq(MineCome.GameplayMovementSample(A,2,true,6),true);eq(#samples,2);eq(f.writes,writes)
 f:fire('tick',.11);eq(f.position.x,7.65)
 eq(horse_pose(7,7.65),true);eq(p.latest.spare,50)
 eq(cart_pose(8,4.56,nil),true);eq(p.latest.horse,false);eq(p.latest.spare,0);eq(p.segment.leading,nil)
 eq(cart_pose(9,6.27,nil),false);f:lastReason('source_velocity_invalid')
end)
test('only horse-to-horse descent permits faster vertical motion with a strict lateral bound',function()
 local f=first_step();eq(horse_pose(4,1),true);eq(horse_pose(5,1.5,4.5),true);f:fire('tick',.11)
 eq(horse_pose(6,2,.58),true);local p=MineCome._gameplay_movement.active
 eq(p.segment.descend,true);eq(p.latest.falling,false);f:fire('tick',.11);eq(f.position.z,.58)
 f:finishPerspective()
 for _,edge in ipairs({'board','ride','up','down','sideways','exit','landing','cart'})do
  f=first_step()
  if edge=='board' then eq(horse_pose(4,7.551),false)
  elseif edge=='cart' then eq(cart_pose(4,1,true),true);eq(cart_pose(5,1,true,nil,-.92),false)
  else
   eq(horse_pose(4,1),true)
   if edge=='ride' then eq(horse_pose(5,2.701),false)
   elseif edge=='up' then eq(horse_pose(5,1,4.701),false)
   elseif edge=='down' then eq(horse_pose(5,1,-1.501),false)
   elseif edge=='sideways' then eq(horse_pose(5,2.701,1),false)
   elseif edge=='exit' then eq(cart_pose(5,4.101,nil),false)
   else eq(cart_pose(5,1,nil,true,-.101),false)end
  end
  f:lastReason('source_velocity_invalid');eq(f:activeTimers(),0)
 end
end)
test('only an ordinary unmounted observation permits switching between cart, horse and boat',function()
 local function cart(seq,x)return cart_pose(seq,x,true)end
 for _,pair in ipairs({{cart,horse_pose},{horse_pose,cart},{cart,boat_pose},{boat_pose,cart},{horse_pose,boat_pose},{boat_pose,horse_pose}})do
  for _,via in ipairs({'direct','spin','glide','fall','ordinary'})do
   local f=first_step();eq(pair[1](4,1),true)
   if via=='spin' then eq(spin(5,200,1,.4),true)
   elseif via=='glide' then eq(f:pose(5,200,1,2,3,0,1,.4,true),true)
   elseif via=='fall' then eq(cart_pose(5,1,nil,true),true)
   elseif via=='ordinary' then eq(cart_pose(5,1,nil),true)end
   eq(pair[2](6,1),via=='ordinary')
   if via=='ordinary' then f:finishPerspective()else f:lastReason('mount_transition_invalid')end
  end
 end
end)
test('horse and boat poses clear spin and glide authority and cannot precede command travel',function()
 for _,mount in ipairs({horse_pose,boat_pose})do
 local f=first_step();eq(spin(4,150,1,.4),true)
 local spin_valid=MineCome.GameplayMovementTakeRiptide(A,player,17,{x=1,y=2,z=3});eq(spin_valid(),true)
 eq(mount(5,1),true);eq(spin_valid(),false);eq(MineCome._gameplay_movement.active.spin,nil)
 eq(f:pose(6,250,1,2,3,0,1,.4,true),true)
 local mode=MineCome.GameplayMovementSceneryMode
 local glide,current=mode(A,player,17,f.position);eq(glide,true)
 eq(mount(7,1),true);eq(current(f.position),false)
 local grounded,valid,scan_z=mode(A,player,17,f.position);eq(grounded,false);eq(valid(f.position),true);eq(scan_z,nil)
 eq(MineCome.GameplayMovementPose(A,8,350,1,2,3,0,1,'depart',1),false);f:lastReason('travel_pose_invalid')
 end
end)
test('minecart boarding and exit each admit one bounded segment and no stored stride',function()
 local f,samples=first_step();local p=MineCome._gameplay_movement.active
 eq(p.latest.spare,50)
 eq(cart_pose(4,6.6,true),true);eq(p.latest.minecart,true);eq(p.latest.spare,0);eq(p.segment.leading,nil)
 local boarding=p.segment;f:fire('tick',.05);assert(f.position.x>1 and f.position.x<6.6)
 eq(cart_pose(5,6.6,true),true);eq(p.segment,boarding);f:fire('tick',.06);eq(f.position.x,6.6)
 eq(cart_pose(6,6.7,true),true);eq(p.segment.leading,nil);eq(p.segment.reserve,nil)
 local writes=f.writes
 eq(MineCome.GameplayMovementSample(A,2,true,6),true);eq(#samples,2);eq(f.writes,writes)
 f:fire('tick',.11);eq(f.position.x,6.7)
 eq(cart_pose(7,6.7,true),true);eq(p.latest.spare,50)
 eq(cart_pose(8,3.61,nil),true);eq(p.latest.minecart,false);eq(p.latest.spare,0);eq(p.segment.leading,nil)
 f:fire('tick',.11);eq(f.position.x,3.61)
 eq(cart_pose(9,5.32,nil),false);f:lastReason('source_velocity_invalid')
end)
test('minecart transition bounds do not extend to steady riding, walking or falls',function()
 for _,edge in ipairs({'board','ride','exit','fall','walk'})do
  local f=first_step()
  if edge=='board' then eq(cart_pose(4,6.601,true),false)
  elseif edge=='walk' then eq(cart_pose(4,6,nil),false)
  else
   eq(cart_pose(4,1,true),true)
   if edge=='ride' then eq(cart_pose(5,2.701,true),false)
   elseif edge=='exit' then eq(cart_pose(5,4.101,nil),false)
   else eq(cart_pose(5,1,nil,true,-.101),false)end
  end
  f:lastReason('source_velocity_invalid');eq(f:activeTimers(),0)
 end
 local f=first_step()
 eq(cart_pose(4,1,true),true);eq(cart_pose(5,1,nil,true,-.1),true)
 local p=MineCome._gameplay_movement.active
 eq(p.latest.spare,0);eq(p.segment.descend,true);f:fire('tick',.11);eq(f.position.z,-.1)
 eq(cart_pose(6,1,nil,true,-4.02),true);f:fire('tick',.11);eq(f.position.z,-4.02)
 f:finishPerspective()
end)
test('only explicit ordinary Play rider poses are accepted',function()
 for _,mount in ipairs({'minecart','horse','boat'})do
 for _,v in ipairs({{flag=false},{flag=1},{flag='true'},{glide=true},{missing_glide=true},{missing_eye=true},
    {eye=.34},{eye=1.71},{eye=0/0},{fall=true},{fall=false},{life='dead'},{solo=1},{spin=true},{spin=false},
    {no_flight=true},{diagnostic=true}})do
  local f=perspective_fixture()
  if v.diagnostic then eq(MineCome.GameplayMovementBegin(A,86400000,-10,10,-10,10,-10,10,true),true)
  else eq(f:beginPerspective(not v.no_flight),true)end
  local marker,glide,eye,mode,generation=true,v.glide or false,v.eye or 1.62,0,1
  if v.flag~=nil then marker=v.flag end
  if v.missing_glide then glide=nil end
  if v.missing_eye then eye=nil end
  if v.diagnostic then mode=nil;generation=nil end
  local flags={[mount]=marker}
  eq(MineCome.GameplayMovementPose(A,1,0,1,2,3,mode,generation,v.life,v.life and 1,nil,nil,nil,eye,glide,v.fall,v.solo,v.spin,flags.minecart,flags.horse,flags.boat),false)
  eq(f.writes,0);eq(f:activeTimers(),0)
 end
 end
 for _,pair in ipairs({{true,true},{true,false},{false,true},{true,nil,true},{nil,true,true},{true,true,true},
   {false,nil,true},{nil,false,true},{nil,true,false},{true,nil,false}})do
  local f=first_step()
  eq(MineCome.GameplayMovementPose(A,4,150,1,2,3,0,1,nil,nil,nil,nil,nil,1.62,false,nil,nil,nil,pair[1],pair[2],pair[3]),false)
  eq(f:activeTimers(),0)
 end
end)
test('boarding retires spin and preserves sequence, lease, bounds and travel checks',function()
 local f=first_step();eq(spin(4,150,1,.4),true)
 local current=MineCome.GameplayMovementTakeRiptide(A,player,17,{x=1,y=2,z=3});eq(current(),true)
 eq(cart_pose(5,1,true),true);eq(current(),false);eq(MineCome._gameplay_movement.active.spin,nil)
 eq(MineCome.GameplayMovementPose(A,6,250,1,2,3,0,1,'depart',1),false);f:lastReason('travel_pose_invalid')
 f=first_step();eq(cart_pose(4,1,true),true)
 eq(MineCome.GameplayMovementPose(A,5,200,4,2,3,0,1,'dead',1),false);f:lastReason('source_velocity_invalid')
 for _,fault in ipairs({'replay','expired','clock','bounds'})do
  f=first_step()
  if fault=='expired' then f.time=f.time+.401 elseif fault=='clock' then f.time=f.time-.001 end
  eq(cart_pose(fault=='replay' and 3 or 4,fault=='bounds' and 11 or 1,true),false)
  f:lastReason(fault=='replay' and 'sequence_replayed_or_invalid' or fault=='bounds' and 'target_outside_capture' or 'source_lease_expired')
 end
end)
test('offset delivery at 20 Hz keeps a steady walk close to the source on uneven frame boundaries',function()
 -- A confirmed 4 m/s walk, advanced exclusively on engine timers.
 -- Vary delivery independently of the 50 ms source timestamps.
 for _,arrival in ipairs({{14,15,17,16,12,11,7,10},{8,20},{8,18,13,23,16,12,20,5,16,25}})do
  for _,fps in ipairs({60,83,100,144})do
   local f=first_step()
   local start=f.time
   local last,confirmed,k=1,1,1
   local sum,square,n,lag=0,0,0,0
   for i=1,math.floor(fps*1.68)do
    local now=i/fps;f.time=start+now
    while now+1e-7>=k*.05+arrival[(k-1)%#arrival+1]*.001+.003 do
     confirmed=1+.2*k
     eq(f:pose(k+3,100+50*k,confirmed,2,3,0),true)
     k=k+1
    end
    f:fire('tick',0)
    local dx=f.position.x-last
    assert(f.position.x<=confirmed and dx>=0)
    if now>.33 then
     n=n+1;sum=sum+dx;square=square+dx*dx
     lag=math.max(lag,(1+4*now-f.position.x)/4)
     assert(dx>.0001 and dx<1.1*4/fps)
    end
    last=f.position.x
   end
   local variation=math.sqrt(math.max(0,square/n-(sum/n)^2))*fps/4
   assert(lag<.080 and variation<.12)
   f:fire('tick',.101);eq(f.position.x,confirmed)
   f:finishPerspective()
  end
 end
end)
test('confirmed walking and Elytra strides remain even across publication and delivery jitter',function()
 -- Run 87576d1f: accepted walks led end-of-tick samples by 32.93 ms
 -- on average. Alternate those phases on one continuous 20 Hz path.
 -- Model transport jitter separately, including the 24 ms p95 batch age.
 local delays={8,18,13,23,16,12,20,5,16,25}
 local phases={0,0,0,-33,-33,-33,0,0,0,0}
 for _,mode in ipairs({'walk','glide'})do
  local glide=mode=='glide'
  local dx,dy,dz=glide and 1.2 or .2,glide and .3 or 0,glide and -.15 or 0
  local eye=glide and .4 or 1.62
  for _,fps in ipairs({60,100,144})do
   local f=perspective_fixture()
   eq(MineCome.GameplayMovementBegin(A,86400000,-100,100,-100,100,-100,100,true,true),true)
   eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,''),true)
   eq(f:pose(1,0,1,2,3,0,1,eye,glide),true);f:fire('tick',.01)
   local start,last,k=f.time,1,1
   local n,square,stalls,lag=0,0,0,0
   for frame=1,fps*2 do
    local now=frame/fps;f.time=start+now
    while true do
     local j=(k-1)%#delays+1
     local source=50*k+(glide and 0 or phases[j])
     if now+1e-7<(source+delays[j])*.001 then break end
     eq(f:pose(k+1,source,1+dx*k,2+dy*k,3+dz*k,0,1,eye,glide),true)
     k=k+1
    end
    f:fire('tick',0)
    local x=f.position.x
    assert(x>=last and x<=1+dx*(k-1))
    if glide then
     local camera=f.pending_camera.position
     eq(camera.x,x);eq(camera.y,f.position.y);eq(camera.z,f.position.z+eye)
     assert(f.position.z>=3+dz*(k-1))
    end
    if now>.35 then
     n=n+1;square=square+((x-last)*fps/(20*dx)-1)^2
     if x==last then stalls=stalls+1 end
     lag=lag+now-(x-1)/(20*dx)
    end
    last=x
   end
   local rms=math.sqrt(square/n)
   print(string.format('PACE_CONFIRMED mode=%s fps=%d rms=%.4f phase_ms=%.2f stalls=%d',mode,fps,rms,lag*1000/n,stalls))
   assert(stalls==0 and rms<.10 and lag/n<.080)
   f:fire('tick',.101);eq(f.position.x,1+dx*(k-1));f:finishPerspective()
  end
 end
end)
test('a repeated walking target on a slow frame preserves pace without extending the stride',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,1.62,false),true);f:fire('tick',.05)
 -- At 50 FPS, the seventh sample is visible on frame 19. The
 -- repeated position on frame 21 used to cut speed to 1.68 m/s.
 local arrival={4,6,9,11,14,17,19}
 local start,last,k=f.time,1,1
 for frame=1,21 do
  f.time=start+frame*.02
  if frame==arrival[k] then
   eq(f:pose(k+1,50*k,1+.2*k,2,3,0,1,1.62,false),true);k=k+1
  elseif frame==21 then
   eq(f:pose(9,387,1+.2*7,2,3,0,1,1.62,false),true)
  end
  f:fire('tick',0)
  local x=f.position.x
  assert(x>=last and x<=1+.2*(k-1))
  if frame==21 then
   local speed=(x-last)*50
   assert(speed>=2.6 and speed<4.5,'speed after repeated sample '..speed)
  end
  last=x
 end
 -- Another echo must not renew the deadline measured from frame 19.
 f:fire('tick',.02)
 eq(f:pose(10,420,1+.2*7,2,3,0,1,1.62,false),true)
 assert(f.position.x>=last and f.position.x<=1+.2*7)
 f:fire('tick',.041);eq(f.position.x,1+.2*7);f:finishPerspective()
end)
test('turning on a third-person view during a boost does not stall or renew the flight',function()
 local f=perspective_fixture()
 eq(MineCome.GameplayMovementBegin(A,86400000,-100,100,-100,100,-100,100,true,true),true)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,''),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true);f:fire('tick',.01)
 -- Sequence of short/long batch intervals seen in an actual rocket
 -- flight. F5 changes the camera, never the motion of the player.
 local delays={9,22,16,7,24,3,13,18,4,23}
 local start,last,k=f.time,2,1
 local sum,n=0,0
 for i=1,168 do
  local now=i/84;f.time=start+now
  if now>=k*.05+delays[(k-1)%#delays+1]*.001 then
   local mode=math.floor(k/8)%3
   eq(f:pose(k+1,50*k,1+.28*k,2+1.62*k,3-.042*k,mode,1,.4,true),true)
   k=k+1
  end
  f:fire('tick',0)
  local dy=f.position.y-last
  assert(dy>=0 and f.position.y<=2+(k-1)*1.62)
  if now>.33 then
   n=n+1;sum=sum+(dy*84/(20*1.62)-1)^2
   assert(dy>.001 and now-(f.position.y-2)/32.4<.09)
  end
  last=f.position.y
 end
 assert(math.sqrt(sum/n)<.07)
 f:fire('tick',.101);eq(f.position.y,2+(k-1)*1.62);f:finishPerspective()
end)
test('a rocket boost stays in motion through repeated and coalesced airborne observations',function()
 -- Real sequence of publication intervals from e18e832b. Two echoes
 -- and a skipped sequence span both camera perspectives. Normalize
 -- the course to 32 m/s so a one-frame stop or doubled speed is clear.
 local dt={50,50,50,50,50,50,60,21,51,49,22,50,29,49,50,85,38,31,51,49,15,51,34,63,51,41,71,82,44,50,50,50}
 local arrival={50,50,50,50,50,50,51,13,53,53,26,62,47,45,44,88,23,47,36,49,25,38,39,53,54,54,67,79,27,50,50,50}
 local f=perspective_fixture()
 eq(MineCome.GameplayMovementBegin(A,86400000,-100,100,-100,100,-100,100,true,true),true)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,''),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true);f:fire('tick',.01)
 local first,source,seq,k,next_at,last,goal=f.time,0,1,1,arrival[1],2,2
 local sum,n,stops=0,0,0
 for ms=10,1600,10 do
  f.time=first+ms*.001
  while next_at and ms>=next_at do
   local skipped=k==29
   seq=seq+(skipped and 2 or 1)
   source=source+dt[k]
   if k~=11 and k~=21 then goal=goal+(skipped and 3.2 or 1.6) end
   eq(f:pose(seq,source,1,goal,3,k>=21 and 1 or 0,1,.4,true),true)
   k=k+1;next_at=arrival[k] and next_at+arrival[k]
  end
  f:fire('tick',0)
  local y=f.position.y
  assert(y>=last and y<=goal)
  if ms>300 and k<=#dt then
   if y==last then stops=stops+1 end
   n=n+1;sum=sum+((y-last)/.32-1)^2
  end
  last=y
 end
 local rms=math.sqrt(sum/n)
 print(string.format('GLIDE_PHASE_CHANGE rms=%.4f stops=%d samples=%d',rms,stops,n))
 assert(k==#dt+1 and n>100 and stops==0 and rms<.15)
 f:fire('tick',.101);eq(f.position.y,goal);f:finishPerspective()
end)
test('two server moves in one boosted sample do not cause a double-speed burst',function()
 local f=perspective_fixture()
 eq(MineCome.GameplayMovementBegin(A,86400000,-100,100,-100,100,-100,100,true,true),true)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,''),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true);f:fire('tick',.01)
 for i=1,7 do
  eq(f:pose(i+1,50*i,1,2+i*1.64,3,0,1,.4,true),true)
  for j=1,5 do f:fire('tick',.01) end
 end
 -- In 7748204c, two packets landed between consecutive observations
 -- 61 ms apart. The second tick was already accepted on the next wire ID.
 local target=2+9*1.64
 eq(f:pose(9,411,1,target,3,0,1,.4,true),true)
 local last=f.position.y
 for j=1,10 do
  -- Cross the deadline by one microsecond on the last frame so
  -- binary rounding of ten .01 additions cannot leave it just shy.
  f:fire('tick',j==10 and .010001 or .01)
  local y=f.position.y
  assert(y>=last and y<=target and y-last<.49)
  last=y
 end
 eq(last,target);f:finishPerspective()
end)
test('a short duplicate and a split step downhill sustain the pace without moving past the confirmed feet',function()
 -- Rounded arrival frames, server intervals and displacements from a
 -- continuous 81 Hz downhill walk. A transition is two vertical updates
 -- and a short stride, often with an early repeated position in between.
 local route={{6,49,214,0},{2,25,0,0},{4,51,215,78},{4,48,137,1},{1,28,223,0},
  {6,55,220,0},{3,49,218,0},{2,17,0,0},{5,51,217,78},{3,50,138,13},
  {3,35,224,0},{4,50,220,0},{4,51,218,0}}
 for _,fall in ipairs({false,true})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local x,z,seq,ms=1,3,1,0
  eq(f:pose(seq,ms,x,2,z,0,1,1.62,false),true)
  local function step()
   local last=copy(f.position);f:fire('tick',1/81)
   local d=f.position.x-last.x
   assert(d>=-1e-7 and f.position.x<=x+1e-6 and f.position.z>=z-1e-6 and f.position.z<=last.z+1e-6)
   return d
  end
  local square,n,stalls=0,0,0
  for cycle=1,3 do
   for _,r in ipairs(route)do
    for i=1,r[1] do
     local d=step()
     if seq>6 then
      n=n+1;square=square+(d*81/4.1-1)^2
      if d<.0001 then stalls=stalls+1 end
     end
    end
    x,z=x+r[3]*.001,z-r[4]*.001
    seq,ms=seq+1,ms+r[2]
    eq(MineCome.GameplayMovementPose(A,seq,ms,x,2,z,0,1,nil,nil,nil,nil,nil,1.62,false,fall and r[4]>20 or nil),true)
   end
  end
  print(string.format('WALK_DESCENT rms=%.4f stalls=%d samples=%d',math.sqrt(square/n),stalls,n))
  assert(math.sqrt(square/n)<.17 and stalls==0)
  -- Holding the last position cannot extend the interpolation forever.
  for i=1,9 do
   if i%2==0 then eq(f:pose(seq+i/2,ms+i*12,x,2,z,0,1,1.62,false),true)end
   step()
  end
  eq(f.position.x,x);eq(f.position.z,z);f:finishPerspective()
 end
end)
test('a late downhill step uses only the remainder of its original 100 ms window',function()
 for _,echo in ipairs({0,4,7})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local seq=1
  local function move(ms,x,z,fall)
   eq(MineCome.GameplayMovementPose(A,seq,ms,x,2,z,0,1,nil,nil,nil,nil,nil,1.62,false,fall),true)
   seq=seq+1
  end
  move(0,1,3);f:fire('tick',.05)
  for k=1,6 do
   move(50*k,1+.216*k,3)
   for _=1,5 do f:fire('tick',.01)end
  end
  local x=1+.216*7
  move(350,x,2.922,true)
  local segment=MineCome._gameplay_movement.active.segment
  assert(segment.walk and segment.step2)
  for frame=1,10 do
   local last=f.position
   if frame==echo then move(350+frame*10,x,2.922,false)end
   f:fire('tick',.01)
   assert(f.position.x>=last.x and f.position.x<=x)
   assert(f.position.z<=last.z and f.position.z>=2.922)
   if frame<=9 then assert(f.position.x>last.x and f.position.x<x,'stopped at frame '..frame)end
  end
  f:fire('tick',.001);assert(math.abs(f.position.x-x)<1e-8 and math.abs(f.position.z-2.922)<1e-8)
  local end_x=f.position.x
  f:fire('tick',.035);eq(f.position.x,end_x)
  f:finishPerspective()
 end
end)
test('a coalesced downhill pair retains pace only across one missing shallow step',function()
 for _,v in ipairs({{2,.357,.233632,true},{2,.357,.24,false},{1,.357,.233632,false},{2,.26,.233632,false}})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local x=1
  for i=1,7 do
   eq(MineCome.GameplayMovementPose(A,i,(i-1)*50,x,2,3,0,1,nil,nil,nil,nil,nil,1.62,false,i==7 or nil),true)
   for _=1,5 do f:fire('tick',.01)end
   if i<7 then x=x+.216 end
  end
  local target=x+v[2]
  eq(MineCome.GameplayMovementPose(A,7+v[1],360,target,2,3-v[3],0,1,nil,nil,nil,nil,nil,1.62,false,true),true)
  local p=MineCome._gameplay_movement.active
  eq(p.segment.step2~=nil,v[4])
  local before=f.position.x
  for k=1,11 do
   f:fire('tick',.01)
   if k==1 and v[4] then assert(f.position.x-before<.051)end
   assert(f.position.x>=before and f.position.x<=target and f.position.z>=3-v[3])
   before=f.position.x
  end
  assert(math.abs(f.position.x-target)<1e-8 and math.abs(f.position.z-(3-v[3]))<1e-8)
  f:finishPerspective()
 end
end)
test('a measured second gravity step preserves the speed of a short landing',function()
 -- Two recorded descents had a 139 mm landing stride between a
 -- 78 mm fall and an early packet containing two horizontal strides.
 for _,case in ipairs({'aligned','split','turn','high','not_airborne','abrupt','not_grounded','gap','stale','fast'})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local x,y,z=1,2,3
  local function move(i,ms,forward,side,down,fall)
   x=x+forward;y=y+side;z=z-down
   eq(MineCome.GameplayMovementPose(A,i,ms,x,y,z,0,1,nil,nil,nil,nil,nil,1.62,false,fall or nil),true)
  end
  for i=1,7 do
   move(i,(i-1)*50,i==1 and 0 or .216,0,0,i==7)
   for j=1,5 do f:fire('tick',.01)end
  end
  move(8,350,.218,0,case=='abrupt' and .010 or .0784,case~='not_airborne')
  for j=1,4 do f:fire('tick',.01)end
  local p=MineCome._gameplay_movement.active
  local timestamp=case=='stale' and 431 or case=='fast' and 360 or 398
  move(case=='gap' and 10 or 9,timestamp,case=='turn' and 0 or .139,case=='turn' and .139 or 0,
   case=='high' and .17 or .1552,case=='not_grounded')
  local aligned=case=='aligned' or case=='split'
  eq(p.segment.step2~=nil,aligned)
  if aligned then
   local function tick()
    local was=f.position.x;f:fire('tick',.01)
    assert(f.position.x>was and f.position.x-was<.056 and f.position.x<=x and f.position.z>=z)
   end
   for j=1,3 do tick()end
   if case=='split' then move(10,449,.146,0,.016);tick();tick();move(11,462,.231,0,0)
   else move(11,451,.377,0,.072)end
   for j=1,5 do tick()end
  end
  f:fire('tick',.101);eq(f.position.x,x);eq(f.position.y,y);eq(f.position.z,z)
  f:finishPerspective()
 end
end)
test('a repeated airborne sample and a short landing cannot exhaust the next confirmed stride early',function()
 -- Engine poses 916, 919, 920, 922. An echo and a partial drop
 -- merged into 354 mm. Another packet came after 106 ms.
 for _,fault in ipairs({'walk','stale','deep','short','long','turn','still_airborne','not_falling','gap'})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  local x,y,z=1,2,3
  local function send(seq,ms,dx,dy,dz,falling)
   x=x+dx;y=y+dy;z=z+dz
   eq(MineCome.GameplayMovementPose(A,seq,ms,x,y,z,0,1,nil,nil,nil,nil,nil,1.62,false,falling or nil),true)
  end
  for i=1,7 do
   send(i,(i-1)*50,i==1 and 0 or .216,0,0,i==7 and fault~='not_falling')
   for j=1,5 do f:fire('tick',.01)end
  end
  for j=1,2 do f:fire('tick',.01)end
  f.time=f.time+.011
  send(fault=='gap' and 11 or 10,fault=='stale' and 421 or 369,
   fault=='short' and .25 or fault=='long' and .52 or fault=='turn' and 0 or .354,
   fault=='turn' and .354 or 0,fault=='deep' and -.12 or -.078,fault=='still_airborne')
  local p=MineCome._gameplay_movement.active
  eq(p.segment.step2~=nil,fault=='walk')
  if fault=='walk' then
   local function advance(dt)
    local old=f.position.x
    f:fire('tick',dt)
    assert(f.position.x>old+.0002 and f.position.x<=x and math.abs(f.position.z-z)<=.181)
   end
   advance(0);advance(.014);advance(.014)
   f.time=f.time+.013
   send(11,420,.223,0,.18)
   advance(0)
   for j=1,7 do advance(.01325)end
   f.time=f.time+.01325
   send(13,521,.438,0,0)
   advance(0)
  end
  f:fire('tick',.101);eq(f.position.x,x);eq(f.position.y,y);eq(f.position.z,z)
  f:finishPerspective()
 end
end)
test('a 30 Hz timer never charges a level echo twice or loses the pace of a paired rise',function()
 -- 30 Hz native frames, 20 Hz accepted walk. The echo and its
 -- successor divide one source interval into 37 and 13 ms.
 local f=first_step()
 local x,z,ms,seq=1,3,100,3
 local function advance(frames,delay,dx,dz,skip)
  for i=1,frames do
   f.time=f.time+.033
   if i==frames then
    seq=seq+(skip and 2 or 1);ms=ms+delay
    x=x+dx;z=z+dz
    eq(f:pose(seq,ms,x,2,z,0),true)
   end
   local a=f.position
   f:fire('tick',0)
   assert(f.position.x>=a.x and f.position.x<=x and f.position.z>=a.z and f.position.z<=z)
   if seq>=10 then
    local speed=(f.position.x-a.x)/.033
    -- On the last frame before a 99 ms gap the next two
    -- positions are still unknown. Require forward motion and
    -- allow a short coast only on this frame.
    local coasting=frames==3 and i==2
    assert(speed>(coasting and 2.2 or 2.6) and speed<5.6,'speed at '..seq..' was '..speed)
   end
  end
 end
 for i=1,8 do advance(i%2+1,50,.216,i==5 and .2 or 0)end
 advance(1,37,0,0)
 advance(1,13,.216,0)
 advance(1,50,.216,0)
 advance(2,50,.216,0)
 advance(1,50,.216,0)
 advance(3,101,.432,.351,true)
 assert(MineCome._gameplay_movement.active.segment.step2)
 advance(2,50,.216,0)
 advance(2,50,.216,0)
 f:fire('tick',.101);eq(f.position.x,x);eq(f.position.z,z)
 f:finishPerspective()
end)
test('single tall steps keep a supported walking rhythm without granting speed or jump authority',function()
 local function rise(seq,x,z,mark,falling,cart)
  return MineCome.GameplayMovementPose(A,seq,(seq-1)*50,x,2,z,0,1,nil,nil,nil,nil,nil,1.62,false,falling,nil,nil,cart,nil,nil,mark)
 end
 for _,v in ipairs({{.31746,true,1,true},{.6,true,1,true},{.601,true,1,false},
                    {.31746,nil,1,false},{.31746,true,2,false}})do
  local f=first_step();local x=1
  for i=1,6 do
   x=x+.216;eq(f:pose(i+3,100+i*50,x,2,3,0),true)
   for k=1,5 do f:fire('tick',.01)end
  end
  x=x+.22364;local z=3+v[1]
  eq(rise(9+v[3],x,z,v[2]),true)
  local q=MineCome._gameplay_movement.active.segment
  eq(q.step2~=nil,v[4])
  if v[4] then assert(q.walk and q.duration>=.06 and q.duration<=.1) end
  for i=1,11 do
   local last=f.position;f:fire('tick',.01)
   assert(f.position.x>=last.x and f.position.x<=x and f.position.z>=last.z and f.position.z<=z)
  end
  assert(math.abs(f.position.x-x)<.0001 and math.abs(f.position.z-z)<.0001)
  f:finishPerspective()
 end
 for _,v in ipairs({{false},{'true'},{true,true},{true,nil,true}})do
  local f=first_step();eq(rise(4,1.22,3.31,v[1],v[2],v[3]),false)
  f:lastReason('terrain_rise_profile_invalid')
 end
 local f=first_step();eq(rise(4,5,3.31,true),false);f:lastReason('source_velocity_invalid')
end)
test('a 30 Hz walk over a tall landing has no catch-up lurch on the next stride',function()
 -- Consecutive frames, source ms, horizontal mm, vertical mm,
 -- airborne, skipped sequence. Includes a double echo on a descent
 -- before the measured 317 mm rise.
 local path={{2,51,216},{1,51,216},{2,51,216},{1,51,216},{2,51,216},
  {1,56,216,0,true,true},{2,49,216,-78,nil,true},{1,46,138,-36},
  {2,51,223},{1,34,220},{1,53,218},{1,17,0,0,true},{1,34,217,-78,true},
  {1,16,0},{1,35,138,-23},{2,64,224,317},{1,38,220},{1,51,218},
  {2,50,217},{1,50,217,-54},{2,50,216},{1,50,216}}
 local f=first_step()
 local seq,ms,x,z=3,100,1,3
 for k,r in ipairs(path)do
  for i=1,r[1]do
   local old=f.position
   f.time=f.time+.033
   if i==r[1]then
    seq=seq+(r[6] and 2 or 1);ms=ms+r[2]
    x=x+r[3]*.001;z=z+(r[4] or 0)*.001
    local rise=r[4]==317 or nil
    eq(MineCome.GameplayMovementPose(A,seq,ms,x,2,z,0,1,nil,nil,nil,nil,nil,1.62,false,r[5],nil,nil,nil,nil,nil,rise),true)
   end
   f:fire('tick',0)
   assert(f.position.x>=old.x and f.position.x<=x)
   if k>16 or k==16 and i==r[1] then
    local speed=(f.position.x-old.x)/.033
    assert(speed>3.4 and speed<5.3,'speed after rise at '..k..' was '..speed)
   end
  end
 end
 f:fire('tick',.101);eq(f.position.x,x);eq(f.position.z,z)
 f:finishPerspective()
end)
test('an uphill walk keeps moving over two late arrivals without running ahead',function()
 -- Native frames, elapsed ms, source ms and optional rise in mm.
 -- An 81 ms interval and a later 75 ms interval ran the segment
 -- down to the last few millimetres of a confirmed step.
 local path={{5,50,50},{5,50,50},{6,57,50},{6,57,51},{6,57,51,118},
  {4,38,51},{4,38,34,286},{5,48,51},{6,58,52},{6,57,49},{4,38,51,60},
  {5,47,51},{6,57,50},{5,48,52},{5,49,50},{3,31,50},{3,33,52},
  {7,81,52,257},{5,58,50},{4,46,50},{7,75,52,34},{4,39,50},{4,39,50}}
 local f=first_step()
 local x,z,ms=1,3,100
 local slow,peak=99,0
 for i,r in ipairs(path)do
  local dt=r[2]*.001/r[1]
  for j=1,r[1]do
   local before=f.position
   f.time=f.time+dt
   if j==r[1]then
    x=x+.216;z=z+.001*(r[4] or 0);ms=ms+r[3]
    eq(f:pose(3+i,ms,x,2,z,0,1,1.62,false),true)
   end
   f:fire('tick',0)
   assert(f.position.x>=before.x and f.position.x<=x and f.position.z>=before.z and f.position.z<=z)
   if i>=18 then
    local speed=(f.position.x-before.x)/dt
    slow=math.min(slow,speed);peak=math.max(peak,speed)
   end
  end
 end
 print(string.format('WALK_LATE_CLIMB min=%.3f peak=%.3f',slow,peak))
 assert(slow>.9 and peak<5.6)
 f:fire('tick',.101);eq(f.position.x,x);eq(f.position.z,z)
 f:finishPerspective()
end)
test('a combined uphill move needs a skipped update and two strides at walking speed',function()
 -- Number of sequences, source ms, horizontal and vertical metres.
 for _,v in ipairs({{2,100,.432,.351,true},{1,100,.432,.351,false},
                    {2,68,.432,.351,false},{2,100,.27,.351,false},{2,100,.432,.61,false}})do
  local f=first_step()
  local x=1
  for i=1,6 do
   x=x+.216;eq(f:pose(i+3,100+i*50,x,2,3,0),true)
   for k=1,5 do f:fire('tick',.01)end
  end
  eq(f:pose(9+v[1],400+v[2],x+v[3],2,3+v[4],0),true)
  eq(MineCome._gameplay_movement.active.segment.step2~=nil,v[5])
  f:fire('tick',.101);eq(f.position.x,x+v[3]);eq(f.position.z,3+v[4])
  f:finishPerspective()
 end
end)
test('switching off descent pacing pays down an early step without a speed jump',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local x=1
 for i=1,17 do
  x=1+(i-1)*.216
  eq(f:pose(i,(i-1)*50,x,2,i<8 and 3 or 2.922,0,1,1.62,false),true)
  for _=1,(i==16 and 4 or 5) do f:fire('tick',.01)end
 end
 -- The next interval crosses the downhill timer with almost a
 -- full step still queued. Only the admitted endpoint may be used.
 x=x+.216
 eq(f:pose(18,850,x,2,2.922,0,1,1.62,false),true)
 local p=MineCome._gameplay_movement.active
 assert(p.segment.descent_until and f.time>=p.segment.descent_until)
 for _=1,3 do
  local prior=f.position.x;f:fire('tick',.01)
  assert(f.position.x>prior+.034 and f.position.x<prior+.051 and f.position.x<=x)
 end
 f:fire('tick',.071);eq(f.position.x,x);f:finishPerspective()
end)
test('a held diagonal walk absorbs a late echo, uneven ground and two advances in one update',function()
 -- Condensed from the 25 degree KCD walk. Each row is frame count,
 -- source interval (ms), horizontal distance and height change (mm).
 local path={{5,50,215,0},{5,50,216,0},{4,50,216,0},{6,50,216,0},{1,10,0,0},
  {5,50,216,-78},{6,50,137,-22},{4,44,223,0},{6,50,220,0},{4,51,218,0},
  {7,55,217,0,2},{4,53,0,0},{6,47,216,-78},{4,50,361,128,2},{5,50,220,0},
  {5,50,218,0},{5,50,0,0},{5,51,217,-78},{5,50,362,-17},{4,36,220,0},
  {6,52,218,0},{5,50,217,0},{2,11,0,0},{8,80,217,-78},{2,23,138,180},
  {7,48,223,0},{3,51,220,0,2},{6,49,218,0},{9,101,434,-39,2},{7,51,216,0},
  {4,52,216,0},{5,46,216,0},{12,101,432,-64,2},{11,100,432,279},{2,36,216,0}}
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local x,y,z,seq,ms=1,2,3,1,0
 eq(f:pose(seq,ms,x,y,z,0,1,1.62,false),true)
 local n,square,holds=0,0,0
 for k,r in ipairs(path)do
  for i=1,r[1]do
   local a=copy(f.position);f:fire('tick',.0097)
   local b=f.position
   assert(b.x>=a.x and b.x<=x and b.y>=a.y and b.y<=y)
   assert(b.z>=math.min(a.z,z)-1e-6 and b.z<=math.max(a.z,z)+1e-6)
   if k>5 then
    local d=math.sqrt((b.x-a.x)^2+(b.y-a.y)^2)
    n=n+1;square=square+(d/(.0097*4.2)-1)^2
    if d<.0002 then
     -- Only the 116.4 ms delivery gap can outlast all confirmed travel.
     assert(k==33 and i==12 and b.x==x and b.y==y)
     holds=holds+1
    end
   end
  end
  seq,ms=seq+(r[5] or 1),ms+r[2]
  x,y,z=x+.0008*r[3],y+.0006*r[3],z+.001*r[4]
  eq(MineCome.GameplayMovementPose(A,seq,ms,x,y,z,0,1,nil,nil,nil,nil,nil,1.62,false,r[4]==-78 or nil),true)
 end
 print(string.format('WALK_UNEVEN rms=%.4f stalls=%d samples=%d',math.sqrt(square/n),holds,n))
 assert(holds<=1 and math.sqrt(square/n)<.24)
 f:fire('tick',.101);eq(f.position.x,x);eq(f.position.y,y);eq(f.position.z,z)
 f:finishPerspective()
end)
test('an airborne flag before the first drop keeps the verified end of a walking step in motion',function()
 -- During a 96 Hz walk the first airborne packet repeated the last
 -- grounded feet at 42 ms. The first actual drop came 54 ms later.
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local x=1
 for i=1,6 do
  eq(f:pose(i,50*(i-1),x,2,3,0,1,1.62,false),true)
  for j=1,5 do f:fire('tick',.0104)end
  x=x+.218
 end
 eq(f:pose(7,300,x,2,3,0,1,1.62,false),true)
 for i=1,4 do f:fire('tick',.0104)end
 eq(MineCome.GameplayMovementPose(A,8,342,x,2,3,0,1,nil,nil,nil,nil,nil,1.62,false,true),true)
 for i=1,5 do
  local before=f.position.x;f:fire('tick',.0106)
  assert(f.position.x>before and f.position.x<=x and f.position.z==3)
 end
 -- The repeat does not authorize any additional distance or time.
 f:fire('tick',.006);eq(f.position.x,x);eq(f.position.z,3)
 eq(f:pose(9,393,x+.217,2,2.922,0,1,1.62,false),true)
 f:fire('tick',.012);assert(f.position.x>x and f.position.z<3)
 f:finishPerspective()
end)
test('several confirmed steps after a stalled link charge the elapsed frame only once',function()
 -- The 205 ms production gap exhausted the old endpoint before four
 -- server steps arrived together. There is no authorized motion in between.
 for _,mode in ipairs({'same','turn','reverse','tall','time','short','mismatch'})do
  local f=first_step();local p=MineCome._gameplay_movement.active
  for i=1,5 do
   eq(f:pose(i+3,100+50*i,1+i*.216,2,3,0,1,1.62,false),true)
   for j=1,5 do f:fire('tick',.01) end
  end
  for j=1,13 do f:fire('tick',.011)end
  local x=1+5*.216;eq(f.position.x,x)
  local seq=mode=='mismatch' and 10 or 12
  local delta=mode=='time' and 265 or 205
  local d=mode=='turn' and 0 or mode=='reverse' and -.864 or mode=='short' and .74 or .864
  local y=mode=='turn' and 2.864 or 2
  local z=mode=='tall' and 3.4 or 3
  f.time=f.time+.012
  eq(f:pose(seq,350+delta,x+d,y,z,0,1,1.62,false),true)
  local seg=p.segment
  assert(seg.started+seg.duration<=seg.sampled_at+.100001)
  if mode=='same' then
   assert(seg.walk and seg.step2 and seg.duration>.11)
   f:fire('tick',0)
   local speed=(f.position.x-x)/.012
   assert(speed>4 and speed<8)
  else assert(not seg.walk and seg.duration<=.1,mode) end
  f:fire('tick',.101);eq(f.position.x,x+d);eq(f.position.y,y);eq(f.position.z,z)
  f:finishPerspective()
 end
end)
test('compressed frame times cannot force a steady walk to burst at twice the speed',function()
 -- Approximate frame timing from a foreground to background transition.
 -- The 50 ms steps arrived only 12 to 28 ms apart for four native ticks.
 local transition={{10,10,10,10,10},{10,10,10,10,10},{10,10,10,10,10},{10,10,10,10,10},
  {11,11,11},{11,11,11,11,11,11},{11},{12,13},{15},{17},{20,24},{28},{36},{38,38}}
 local sparse={{50},{50},{50},{50},{50},{66},{32},{64},{12},{28},{17},{20},{52},{36},{60},{50},{50}}
 for _,frames in ipairs({transition,sparse})do
  local f=first_step()
  local last,peak=1,0
  for k,ticks in ipairs(frames)do
   local goal=1+k*.216
   for j,ms in ipairs(ticks)do
    f.time=f.time+ms*.001
    if j==1 then eq(f:pose(k+3,100+k*50,goal,2,3,0),true) end
    local q=MineCome._gameplay_movement.active.segment
    assert(q.started+q.duration<=q.sampled_at+.100001)
    f:fire('tick',0)
    assert(f.position.x>=last and f.position.x<=goal)
    if k>=5 then peak=math.max(peak,(f.position.x-last)*1000/ms) end
    last=f.position.x
   end
  end
  print(string.format('WALK_BURST peak=%.3f',peak))
  assert(peak<6.5)
  f:fire('tick',.11);eq(f.position.x,1+#frames*.216)
  f:finishPerspective()
 end
end)

test('shallow ground and sweeping turns retain a steady horizontal stride',function()
 -- Independent camera frame periods and early/late server arrivals.
 -- A small change of support must not force a full easing restart.
 local arrival={8,18,7,13,11,22,9,19,17,5,20}
 local offset={0,4,-3,1,3,-1,0,-2,5,-3,1}
 for _,name in ipairs({'slope','bend'})do
  for _,fps in ipairs({57,76,91,114,141})do
   local f=first_step();local start=f.time
   local last,confirmed=copy(f.position),copy(f.position)
   local n,square,stalls,phase,vertical=0,0,0,0,0
   local k=1
   for i=1,math.floor(fps*1.62)do
    local now=i/fps;f.time=start+now
    local j=(k-1)%#arrival+1
    local source=k*50+offset[j]
    if now+1e-7>=(source+arrival[j])*.001 then
     local angle=name=='bend' and k*.205 or 0
     local x,y=confirmed.x+.2*math.cos(angle),confirmed.y+.2*math.sin(angle)
     local z=3+math.floor((k+1)/5)*.0625
     eq(f:pose(k+3,100+source,x,y,z,0),true)
     confirmed={x=x,y=y,z=z};k=k+1
    end
    f:fire('tick',0)
    local v=f.position
    assert(v.z<=confirmed.z and v.z>=last.z)
    local d=math.sqrt((v.x-last.x)^2+(v.y-last.y)^2)
    if now>.33 then
     local left=math.sqrt((v.x-confirmed.x)^2+(v.y-confirmed.y)^2)
     n=n+1;square=square+(d*fps/4-1)^2
     phase=phase+(now-(k-1)*.05+left*.25)
     vertical=math.max(vertical,(v.z-last.z)*fps)
     if d<.0001 then stalls=stalls+1 end
    end
    last=copy(v)
   end
   local rms=math.sqrt(square/n)
   assert(rms<.11 and phase/n<.075 and stalls==0 and vertical<1.10)
   print(string.format('WALK_HILL route=%s fps=%d rms=%.4f phase_ms=%.2f stalls=%d max_vertical=%.3f',name,fps,rms,phase*1000/n,stalls,vertical))
   f:fire('tick',.11);eq(f.position.x,confirmed.x);eq(f.position.y,confirmed.y);eq(f.position.z,confirmed.z)
   f:finishPerspective()
  end
 end
end)

test('supported climbs keep horizontal pace across long frames and changing delivery order',function()
 -- A 32 m live walk crossed rises over 20 cm. At 30 FPS, processing
 -- each accepted stride just before the timer lost half a frame.
 local lag={8,18,7,13,11,22,9,19,17,5,20}
 local offset={0,4,-3,1,3,-1,0,-2,5,-3,1}
 for _,fps in ipairs({30,60,93,115})do
  for _,mixed in ipairs({false,true})do
   local f=first_step()
   local start=f.time
   local x,y,z,k=1,2,3,1
   local n,square,phase=0,0,0
   for i=1,math.floor(fps*1.8)do
    local now=i/fps;f.time=start+now
    local before=copy(f.position)
    local late=mixed and i%3==2
    if late then f:fire('tick',0)end
    local j=(k-1)%#lag+1
    local ms=k*50+offset[j]
    if now+1e-7>=(ms+lag[j])*.001 then
     x=x+.216*math.cos(.07*k);y=y+.216*math.sin(.07*k)
     if k%6==0 then z=z+.208 end
     eq(f:pose(k+3,100+ms,x,y,z,0),true);k=k+1
    end
    if not late then f:fire('tick',0)end
    local p=f.position
    assert(p.z>=before.z and p.z<=z and (p.z-before.z)*fps<3.5)
    if now>.33 then
     local d=math.sqrt((p.x-before.x)^2+(p.y-before.y)^2)
     assert(d>.0002 and d*fps<5.5)
     n=n+1;square=square+(d*fps/4.32-1)^2
     phase=phase+now-(k-1)*.05+math.sqrt((x-p.x)^2+(y-p.y)^2)/4.32
    end
   end
   local rms=math.sqrt(square/n)
   print(string.format('WALK_CLIMB fps=%d mixed=%s rms=%.4f phase_ms=%.2f',fps,tostring(mixed),rms,1000*phase/n))
   assert(rms<(mixed and .16 or .10) and phase/n<(mixed and .09 or .08))
   f:fire('tick',.101);eq(f.position.x,x);eq(f.position.y,y);eq(f.position.z,z)
   f:finishPerspective()
  end
 end
end)

test('turning, stopping, stepping up and flying cannot inherit a horizontal arrival reserve',function()
 for _,change in ipairs({'turn','step','idle','glide','reverse','slow'})do
  local f=first_step()
  local function advance(seq,time,x,y,z,height,glide)
   f.time=f.time+(seq==5 and .038 or .05)
   eq(f:pose(seq,time,x,y,z,0,1,height,glide),true);f:fire('tick',0)
   return MineCome._gameplay_movement.active.segment
  end
  advance(4,150,1.2,2,3)
  local segment=advance(5,200,1.4,2,3)
  assert(segment.reserve and segment.reserve>0 and segment.reserve<=.018)
  if change=='idle' then
   eq(advance(6,250,1.4,2,3),segment)
   eq(advance(7,300,1.6,2,3).reserve,nil)
  elseif change=='turn' then eq(advance(6,250,1.4,2.2,3).reserve,nil)
  elseif change=='glide' then eq(advance(6,250,1.6,2,3,.4,true).reserve,nil)
  elseif change=='step' then eq(advance(6,250,1.6,2,3.1).reserve,nil)
  elseif change=='reverse' then eq(advance(6,250,1.2,2,3).reserve,nil)
  else eq(advance(6,320,1.6,2,3).reserve,nil) end
  f:finishPerspective()
 end
end)
-- Opt in only for the two explicit game-thread callbacks. Keep the
-- timer-only assertion in the ordinary fixture for all other invocations.
local function early_call(f,pose,call)
 local original=player.SetWorldPos
 player.SetWorldPos=function(who,v)
  eq(who,player);eq(f.callback,false)
  eq(MineCome._gameplay_movement.active.sequence,pose)
  f.position=copy(v);f.writes=f.writes+1
  if f.write_error then error('early write failed')end
  if f.wrong then f.position.x=f.position.x+.2 end
  if f.unsafe_after then f.velocity.x=1 end
 end
 local ok,why=call()
 player.SetWorldPos=original
 return ok,why
end
local function paired(f,seq,pose)
 return early_call(f,pose,function()return MineCome.GameplayMovementSample(A,seq,true,pose)end)
end
local function solo(f,x,z,tag,mode,eye,gliding,falling)
 return early_call(f,4,function()
  return MineCome.GameplayMovementPose(A,4,150,x,2,z,mode or 0,1,nil,nil,nil,nil,nil,eye or 1.62,gliding or false,falling,tag)
 end)
end
-- Only the explicit mapped first-person profile may ask KCD to advance
-- the camera in the same game-thread callback as an early foot write.
local function walking_eye(lag)
 local f,samples=first_step(true)
 local current=System.GetViewCameraPos
 local initial=current();local native=false
 System.GetViewCameraPos=function()
  if not native and not f.camera then return copy(initial) end
  return current()
 end
 local p=MineCome._gameplay_movement.active
 -- Exercise both kinds of engine readback, independently of GetHeadPos.
 p.set_camera=function(position,direction)
  f.camera_writes=f.camera_writes+1
  if f.camera_error then error('camera write failed')end
  local view={position=copy(position),direction={x=direction[1],y=direction[2],z=direction[3]}}
  if lag then f.pending_camera=view else f.camera=view end
 end
 return f,samples,p,function()native=true end
end
test('a confirmed first step follows measured feet immediately, stays live through a turn and releases at rest',function()
 for _,method in ipairs({'paired','solo'})do
  for _,x in ipairs({.902,1.098})do
   local f,samples,p,release=walking_eye()
   if method=='paired' then
    eq(f:pose(4,150,x,2,3.0625,0),true)
    local ok,why=paired(f,2,4);eq(ok,true);eq(why,'sampled')
   else
    eq(solo(f,x,3.0625,4),true);eq(#samples,1)
    eq(MineCome.GameplayMovementSample(A,2,true),true)
   end
   eq(#samples,2);eq(f.camera_writes,1);eq(p.camera_owned,true)
   local at=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
   assert(math.abs(at-f.position.x)<.000001 and math.abs(at-1)>.005 and math.abs(at-1)<.025)
   f.look={x=1,y=0,z=0};f:fire('tick',.01)
   eq(f.camera.direction.x,1);eq(f.camera.position.x,f.position.x)
   assert(math.abs(f.camera.position.z-f.position.z-1.6)<.000001)
   f:fire('tick',.06);eq(f.camera.position.x,x);eq(f.position.x,x)
   release();f:fire('tick',.01);f:fire('tick',.01)
   eq(p.walk_eye,nil);eq(p.camera_owned,false);eq(f.resets,1)
   f:finishPerspective();eq(f.body_visible,true)
  end
 end
end)
test('a captured departure may replace one idle pose without estimating a stride',function()
 for _,edge in ipairs({{5,151,.10,true},{5,200,-.10,true},{5,201,.10,false},{6,155,.10,false},{5,150,.015,false}}) do
  local f,samples,p,release=walking_eye()
  local seq,source,dx,follow=edge[1],edge[2],edge[3],edge[4]
  eq(f:pose(seq,source,1+dx,2,3,0),true)
  eq(p.segment.walk,nil)
  local ok,why=paired(f,2,seq)
  eq(ok,true);eq(why,follow and 'sampled' or 'camera_pending')
  eq(f.camera_writes,follow and 1 or 0)
  eq(#samples,follow and 2 or 1)
  if follow then
   eq(f.camera.position.x,f.position.x)
   assert((f.position.x-1)/dx>0 and (f.position.x-1)/dx<.25)
  end
  release();f:fire('tick',.101);eq(f.position.x,1+dx)
  f:fire('tick',.01);f:fire('tick',.01)
  f:finishPerspective()
 end
end)
test('an old camera inside the usual three centimetres does not count as a first step',function()
 local f,samples,p,release=walking_eye(true)
 eq(f:pose(4,150,1.1,2,3,0),true)
 local ok,why=paired(f,2,4)
 eq(ok,true);eq(why,'camera_pending');eq(#samples,1)
 local actual=f.position.x;assert(actual>1.005 and actual<1.03)
 eq(p.paired_views,nil);eq(System.GetViewCameraPos().x,1)
 f:fire('tick',.01);eq(#samples,2)
 assert(math.abs(tonumber(samples[2]:match('"camera":{"x":([^,]+)'))-actual)<.000001)
 release();f:finishPerspective()
end)
test('only a settled native ground view can take the fast camera path',function()
 for _,bad in ipairs({'native','turn','calibration','steep','lifecycle','crouch','drop','mount','failure'})do
  local f,samples,p,release=walking_eye()
  if bad=='native' then release()
  elseif bad=='turn' then System.GetViewCameraDir=function()return{x=1,y=0,z=0}end
  elseif bad=='calibration' then p.low_calibration=true
  elseif bad=='steep' then f.look={x=0,y=.8,z=-.6}
  elseif bad=='failure' then f.camera_error=true end
  if bad=='mount' then eq(horse_pose(4,1.1),true)
  else eq(f:pose(4,150,1.1,2,bad=='drop' and 2.88 or 3,0,1,bad=='crouch' and 1.27 or 1.62,false),true) end
  if bad=='lifecycle' then p.lifecycle={phase='exact'} end
  local ok,why=paired(f,2,4)
  if bad=='failure' then
   eq(ok,false);eq(why,'camera_write_failed');eq(#samples,1)
  else
   eq(ok,true);eq(f.camera_writes,0);eq(p.walk_eye,nil)
  end
  release();f:finishPerspective();eq(f.body_visible,true)
 end
end)
test('an unpaired confirmed start advances only the original stride and never emits a view',function()
 for _,x in ipairs({.902,1.098})do for _,z in ipairs({2.9375,3,3.0625})do
  local f,samples=first_step();local writes,timers=f.writes,f.serial
  local ok,why=solo(f,x,z,4)
  eq(ok,true);eq(why,'queued');eq(#samples,1);eq(f.serial,timers)
  eq(f.writes,writes+1);local now=copy(f.position)
  local ratio=(now.x-1)/(x-1)
  assert(ratio>0 and ratio<.25 and math.abs(now.z-(3+ratio*(z-3)))<.000001)
  f:fire('tick',0);eq(f.writes,writes+1);eq(#samples,1)
  f:fire('tick',.01);assert(math.abs(f.position.x-1)>math.abs(now.x-1))
  f:fire('tick',.06);eq(f.position.x,x);eq(f.position.z,z)
  f:finishPerspective()
  assert(f.logs[#f.logs]:find('"solo_start_writes":1,"paired_start_writes":0',1,true))
 end end
end)
test('separate view after a solo start observes a real camera and turns stay live',function()
 for _,mode in ipairs({'lag','updated','turn','duplicate'})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  if mode~='updated' then System.GetViewCameraPos=function()return{x=1,y=2,z=4.61}end end
  eq(solo(f,1.1,3,4),true)
  if mode=='duplicate' then eq(f:pose(5,152,1.1,2,3,0),true) end
  if mode=='turn' then System.GetViewCameraDir=function()return{x=1,y=0,z=0}end end
  local ok,why=MineCome.GameplayMovementSample(A,2,true);eq(ok,true)
  if mode=='updated' or mode=='turn' then eq(why,'sampled')
  else
   eq(why,'camera_pending');eq(#samples,1)
   System.GetViewCameraPos=read;f:fire('tick',.01)
  end
  eq(#samples,2)
  local x=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
  if mode=='turn' then eq(x,1) else assert(x>1.005 and x<=1.1) end
  f:finishPerspective()
 end
end)
test('unpaired timing hints cannot advance another sequence, an aerial pose or a late timer',function()
 for _,mode in ipairs({'missing','wrong','up','fall','glide','crouch','timer','third','pending','displaced'})do
  local f,samples=first_step();local writes=f.writes
  if mode=='timer' then f.time=f.time+.035 end
  if mode=='pending' then MineCome._gameplay_movement.active.pending_view={seq=1,with_aim=true}end
  if mode=='displaced' then f.position.x=1.02 end
  local tag=4;if mode=='wrong' then tag=3 elseif mode=='missing' then tag=nil end
  local ok=solo(f,1.1,mode=='up' and 3.12 or 3,tag,mode=='third' and 1 or 0,
   mode=='glide' and .4 or mode=='crouch' and 1.27 or 1.62,mode=='glide',mode=='fall')
  eq(ok,true);eq(f.writes,writes);eq(#samples,1);f:finishPerspective()
 end
end)
test('a solo write checks the player before and after moving',function()
 for _,fault in ipairs({'wrong','write_error','unsafe_after','unsafe_before'})do
  local f,samples=first_step();local count=f.writes
  if fault=='unsafe_before' then f.velocity.y=1 else f[fault]=true end
  local ok,why=solo(f,1.1,3,4);eq(ok,false)
  eq(why,fault:find('unsafe') and 'native_input_or_velocity' or 'position_write_failed')
  if fault=='unsafe_before' then eq(f.writes,count) end
  eq(#samples,1);f:finishPerspective();eq(f:activeTimers(),0)
 end
end)
test('first view can start only its own accepted segment with the original timer and interpolation',function()
 for _,x in ipairs({.902,1.098})do for _,z in ipairs({2.9375,3,3.0625})do
  local f,samples=first_step();local writes,timers=f.writes,f.serial
  eq(f:pose(4,150,x,2,z,0),true);eq(f.writes,writes)
  local ok,why=paired(f,2,4)
  eq(ok,true);eq(why,'sampled');eq(#samples,2);eq(f.serial,timers)
  eq(f.writes,writes+1);local now=copy(f.position)
  local ratio=(now.x-1)/(x-1)
  assert(ratio>0 and ratio<.25 and math.abs(now.z-(3+ratio*(z-3)))<.000001)
  assert(math.abs(tonumber(samples[2]:match('"camera":{"x":([^,]+)'))-now.x)<.00001)
  f:fire('tick',0);eq(f.writes,writes+1);eq(#samples,2)
  eq(paired(f,3,4),true);eq(f.writes,writes+1)
  f:fire('tick',.01);assert(math.abs(f.position.x-1)>math.abs(now.x-1))
  f:fire('tick',.06);eq(f.position.x,x);eq(f.position.z,z)
  f:finishPerspective()
  assert(f.logs[#f.logs]:find('"paired_start_writes":1,"paired_start_views":1',1,true))
 end end
end)
test('first pose can advance feet but the original view still needs real camera movement',function()
 for _,mode in ipairs({'motion','stationary','turn','close','replace'})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.61}end
  eq(f:pose(4,150,1.1,2,3,0),true)
  local ok,why=paired(f,2,4);eq(ok,true);eq(why,'camera_pending');eq(#samples,1)
  local first=f.position.x;assert(first>1.005 and first<1.025)
  if mode=='motion' then System.GetViewCameraPos=read end
  if mode=='turn' then f.look={x=.02,y=math.sqrt(1-.0004),z=0}end
  if mode=='replace' then eq(paired(f,3,4),true);eq(#samples,2)end
  if mode~='close' then
   f:fire('tick',.008)
   if mode=='stationary' then eq(#samples,1);f:fire('tick',.016)end
   eq(#samples,2)
   local actual=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
   if mode=='motion' then assert(actual>=first and actual<1.1)else eq(actual,1)end
   if mode=='replace' then assert(samples[2]:find('"seq":3,',1,true))end
  end
  f:finishPerspective();eq(f:activeTimers(),0)
  if mode=='close' then eq(#samples,1)end
 end
end)
test('fast timers cannot spend a confirmed start on the unchanged pre-step view',function()
 for _,solo_mode in ipairs({false,true})do
  for _,mode in ipairs({'changed','turn','deadline','replacement'})do
   local f,samples=first_step();local read=System.GetViewCameraPos
   System.GetViewCameraPos=function()return{x=1,y=2,z=4.61}end
   if solo_mode then
    eq(solo(f,1.1,3,4),true)
    eq(MineCome.GameplayMovementSample(A,2,true),true)
   else
    eq(f:pose(4,150,1.1,2,3,0),true);eq(paired(f,2,4),true)
   end
   f:fire('tick',.005);eq(#samples,1)
   f:fire('tick',.005);eq(#samples,1)
   local old=copy(f.position)
   if mode=='changed' then System.GetViewCameraPos=read end
   if mode=='turn' then f.look={x=.02,y=math.sqrt(1-.0004),z=0} end
   if mode=='replacement' then eq(MineCome.GameplayMovementSample(A,3,true),true) end
   f:fire('tick',mode=='deadline' and .011 or .005);eq(#samples,2)
   local x=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
   if mode=='changed' then assert(math.abs(x-old.x)<.000001) else eq(x,1) end
   if mode=='replacement' then assert(samples[2]:find('"seq":3,',1,true)) end
   f:finishPerspective();eq(f:activeTimers(),0)
  end
 end
end)
test('stale, held, special or non-matching steps never write during a sample',function()
 for _,mode in ipairs({'late','timer','duplicate','wrong','up','flight','safe','noaim','paused','clock'})do
  local f=first_step();local writes=f.writes
  if mode=='timer' then f.time=f.time+.035 end
  eq(f:pose(4,150,1.1,2,mode=='up' and 3.12 or 3,0,1,mode=='flight' and .4 or 1.62,mode=='flight'),true)
  if mode=='late' then f.time=f.time+.001 end
  if mode=='duplicate' then eq(f:pose(5,152,1.1,2,3,0),true)end
  if mode=='paused' then f.velocity.y=1 end
  if mode=='clock' then f.time=f.time-.001 end
  local seq=mode=='wrong' and 3 or mode=='duplicate' and 5 or mode=='safe' and 999 or 4
  local ok=MineCome.GameplayMovementSample(A,2,mode~='noaim',seq)
  eq(ok,mode~='paused' and mode~='clock');eq(f.writes,writes)
  f:finishPerspective()
 end
end)
test('failed early writes and unsafe readbacks terminate without sending a synthetic view',function()
 for _,fault in ipairs({'wrong','write_error','unsafe_after'})do
  local f,samples=first_step()
  eq(f:pose(4,150,1.1,2,3,0),true);f[fault]=true
  local ok,why=paired(f,2,4)
  eq(ok,false);eq(why,fault=='unsafe_after' and 'native_input_or_velocity' or 'position_write_failed')
  eq(#samples,1);f:finishPerspective();eq(f:activeTimers(),0)
 end
end)

test('paired start samples actual camera after the first confirmed step without an extra console request',function()
 for _,x in ipairs({.902,1.098})do
  local f,samples=first_step()
  eq(f:pose(4,150,x,2,3,0),true)
  local ok,why=MineCome.GameplayMovementSample(A,2,true)
  eq(ok,true);eq(why,'camera_pending');eq(#samples,1);eq(f.position.x,1)
  f:fire('tick',0);eq(#samples,2)
  local camera=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
  assert(math.abs(camera-f.position.x)<.000001 and math.abs(camera-1)>.005 and math.abs(camera-1)<.098)
  assert(samples[2]:find('"seq":2,',1,true) and samples[2]:find('"pose_seq":4,',1,true))
  eq(MineCome.GameplayMovementSample(A,3,true),true);eq(#samples,3)
  f:fire('tick',.05);eq(f.position.x,x);eq(#samples,3)
  f:finishPerspective()
  assert(f.logs[#f.logs]:find('"deferred_step_views":1,"same_tick_step_views":1',1,true))
 end
end)
test('a lagging first person camera waits at most one extra callback and never borrows requested feet',function()
 for _,delayed in ipairs({true,false})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
  eq(f:pose(4,150,1.1,2,3,0),true);eq(MineCome.GameplayMovementSample(A,2,true),true)
  f:fire('tick',.005);eq(#samples,1);local first=f.position.x
  if delayed then System.GetViewCameraPos=read end
  f:fire('tick',.01);eq(#samples,2)
  local camera=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
  assert(math.abs(camera-(delayed and first or 1))<.000001)
  System.GetViewCameraPos=read;f:finishPerspective()
 end
end)
test('slow and bobbing native cameras do not consume a paired walking sample before horizontal motion',function()
 for _,case in ipairs({{1/60,0,0},{.008,0,.012},{.008,-.008,0}})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  eq(f:pose(4,150,1.1,2,3,0),true);eq(MineCome.GameplayMovementSample(A,2,true),true)
  -- The view at request time had neither bob nor recoil.
  System.GetViewCameraPos=function()return{x=1+case[2],y=2,z=4.6+case[3]}end
  f:fire('tick',case[1]);eq(#samples,1);local advanced=f.position.x
  System.GetViewCameraPos=read;f:fire('tick',case[1]);eq(#samples,2)
  assert(math.abs(tonumber(samples[2]:match('"camera":{"x":([^,]+)'))-advanced)<.000001)
  f:finishPerspective()
 end
end)
test('separate sample between the first foot write and native camera follows that step once',function()
 for _,sign in ipairs({-1,1})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
  eq(f:pose(4,150,1,2+sign*.1,3,0),true)
  f:fire('tick',.01);local advanced=f.position.y
  local ok,why=MineCome.GameplayMovementSample(A,2,true)
  eq(ok,true);eq(why,'camera_pending');eq(#samples,1)
  System.GetViewCameraPos=read;f:fire('tick',.01);eq(#samples,2)
  assert(math.abs(tonumber(samples[2]:match('"camera":{"x":[^,]+,"y":([^,]+)'))-advanced)<.000001)
  eq(MineCome.GameplayMovementSample(A,3,true),true);eq(#samples,3)
  f:finishPerspective()
 end
end)
test('repeated feet retain the first camera handoff before and after the movement timer',function()
 for _,phase in ipairs({'pose','request','timer'})do
  local f,samples=first_step();local read=System.GetViewCameraPos
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
  eq(f:pose(4,150,1.1,2,3,0),true)
  if phase=='request' then eq(MineCome.GameplayMovementSample(A,2,true),true)end
  if phase=='timer' then f:fire('tick',.008)end
  eq(f:pose(5,153,1.1,2,3,0),true)
  eq(f:pose(6,156,1.1,2,3,0,2),true)
  if phase~='request' then eq(MineCome.GameplayMovementSample(A,2,true),true)end
  if phase~='timer' then f:fire('tick',.008)end
  eq(#samples,1)
  local first=f.position.x;assert(first>1.005 and first<1.1)
  System.GetViewCameraPos=read;f:fire('tick',.008);eq(#samples,2)
  assert(samples[2]:find('"pose_seq":6,',1,true) and samples[2]:find('"seq":2,',1,true))
  assert(math.abs(tonumber(samples[2]:match('"camera":{"x":([^,]+)'))-first)<.000001)
  f:fire('tick',.05);eq(f.position.x,1.1);eq(#samples,2)
  f:finishPerspective()
 end
end)
test('identical first steps never refresh the native camera timer or hide a turn',function()
 for _,turn in ipairs({true,false})do
  local f,samples=first_step()
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
  eq(f:pose(4,150,1.1,2,3,0),true);eq(MineCome.GameplayMovementSample(A,2,true),true)
  f.time=f.time+(turn and .001 or .018)
  eq(f:pose(5,156,1.1,2,3,0),true)
  if turn then f.look={x=.02,y=math.sqrt(1-.0004),z=0}end
  f:fire('tick',.005);eq(#samples,2)
  eq(tonumber(samples[2]:match('"camera":{"x":([^,]+)')),1)
  f:finishPerspective()
 end
end)

test('a turn, late timer, or superseding sample does not wait on a walking camera',function()
 for _,case in ipairs({'turn','late','replace','ended'})do
  local f,samples=first_step()
  System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
  eq(f:pose(4,150,1.1,2,3,0),true);eq(MineCome.GameplayMovementSample(A,2,true),true)
  if case=='turn' then f.look={x=.02,y=math.sqrt(1-.0004),z=0}end
  f:fire('tick',case=='late' and .035 or .008)
  if case=='ended' then
   eq(#samples,1);f:finishPerspective();eq(f:activeTimers(),0);eq(#samples,1)
  else
   if case=='replace' then
    eq(#samples,1);eq(MineCome.GameplayMovementSample(A,3,true),true)
    assert(samples[2]:find('"seq":3,',1,true))
   end
   eq(#samples,2);f:fire('tick',.01);eq(#samples,2);f:finishPerspective()
  end
 end
end)
test('a retracted or superseded first step cannot publish an old request',function()
 local f,samples=first_step()
 eq(f:pose(4,150,1.1,2,3,0),true)
 eq(MineCome.GameplayMovementSample(A,2,true),true);eq(MineCome.GameplayMovementSample(A,3,true),true)
 f:fire('tick',.01);eq(#samples,2);assert(samples[2]:find('"seq":3,',1,true));f:finishPerspective()
 f,samples=first_step()
 eq(f:pose(4,150,1.1,2,3,0),true);eq(MineCome.GameplayMovementSample(A,2,true),true)
 f.write_error=true;f:fire('tick',.01);eq(#samples,1);f:finishPerspective()
end)
test('shallow walking starts share the first real view but a vertical correction never waits',function()
 for _,z in ipairs({2.9375,3.0625})do
  local f,samples=first_step()
  eq(f:pose(4,150,1.098,2,z,0),true)
  local ok,why=MineCome.GameplayMovementSample(A,2,true)
  eq(ok,true);eq(why,'camera_pending');eq(#samples,1)
  f:fire('tick',0);eq(#samples,2)
  local x=tonumber(samples[2]:match('"camera":{"x":([^,]+)'))
  assert(x>1.005 and math.abs(x-f.position.x)<.00001)
  assert((f.position.z-3)*(z-3)>0 and math.abs(f.position.z-3)<.0625)
  f:finishPerspective()
 end
 local f,samples=first_step()
 eq(f:pose(4,150,1,2,3.0625,0),true)
 eq(MineCome.GameplayMovementSample(A,2,true),true);eq(#samples,2)
 f:finishPerspective()
end)
test('no deferral for an already advanced camera, vertical movement or an unpaired request',function()
 for _,mode in ipairs({'moved','jump','no_aim','third'})do
  local f,samples=first_step()
  eq(f:pose(4,150,1.1,2,mode=='jump' and 3.1 or 3,mode=='third' and 1 or 0),true)
  if mode=='moved' then f:fire('tick',.01)end
  eq(MineCome.GameplayMovementSample(A,2,mode~='no_aim'),true)
  eq(#samples,2);f:finishPerspective()
 end
end)
test('camera reply directory belongs to one active run before first pose and view',function()
 local f=fixture();eq(MineCome.GameplayMovementViewChannel(A,view_dir),false)
 eq(f:begin(),true);eq(MineCome.GameplayMovementViewChannel(A,view_dir),false);MineCome.GameplayMovementEnd(A)
 f=perspective_fixture();eq(f:beginPerspective(),true);eq(MineCome.GameplayMovementViewChannel(B,view_dir),false)
 local atLimit='C:/'..string.rep('a',215-3-#evidence_suffix)..evidence_suffix
 for _,dir in ipairs({false,42,'','C:',view_dir..'/',view_dir..'/camera-reply.xml',view_dir:sub(1,-33)..B,
  'C:/extra'..evidence_suffix:gsub('112233','11223'),'C:/extra'..evidence_suffix:gsub('20261214','202614'),
  'C:/extra'..evidence_suffix:gsub('evidence','other'),'C:/x'..atLimit:sub(3),'//'..view_dir,
  'A:relative'..evidence_suffix,'/tmp'..evidence_suffix,'D:\\Test'..evidence_suffix,
  'C:/a//b'..evidence_suffix,'C:/a/../b'..evidence_suffix,'C:/.'..evidence_suffix,
  'C:/d.'..evidence_suffix,'C:/d '..evidence_suffix,'C:/nul.txt'..evidence_suffix,
  'C:/aux'..evidence_suffix,'C:/COM4'..evidence_suffix,'C:/lpT1.dat'..evidence_suffix,
  'C:/x:y'..evidence_suffix,'C:/x\0y'..evidence_suffix,'C:/a\nb'..evidence_suffix,
  "C:/quote'"..evidence_suffix,'C:/a%b'..evidence_suffix})do
  local ok,why=MineCome.GameplayMovementViewChannel(A,dir);eq(ok,false);eq(why,'view_channel_path')
 end
 eq(MineCome.GameplayMovementViewChannel(A,nil),false)
 eq(MineCome.GameplayMovementViewChannel(A,atLimit),true);eq(MineCome.GameplayMovementViewChannel(A,view_dir),false)
 f:finishPerspective();eq(MineCome.GameplayMovementViewChannel(A,view_dir),false)
 f=perspective_fixture();f:beginPerspective();eq(f:pose(1,0,1,2,3,0),true)
 eq(MineCome.GameplayMovementViewChannel(A,view_dir),false);f:finishPerspective()
 f=perspective_fixture();f:beginPerspective();eq(MineCome.GameplayMovementSample(A,1,true),true)
 eq(MineCome.GameplayMovementViewChannel(A,view_dir),false);f:finishPerspective()
end)
test('combat streams require opt-in and isolate failed replies from the view',function()
 local function send(...)return MineCome.GameplayMovementCombatReply(...)end
 local f=perspective_fixture();local writes={}
 eq(f:beginPerspective(),true)
 eq(MineCome.GameplayMovementViewChannel(A,view_dir,false),false)
 eq(MineCome.GameplayMovementViewChannel(A,view_dir),true)
 eq(send(A,'projectile','{}'),false);f:finishPerspective()
 for _,fault in ipairs({'missing','throw','false','nil','truthy'})do
  f=perspective_fixture();eq(f:beginPerspective(),true)
  eq(MineCome.GameplayMovementViewChannel(A,view_dir,true),true)
  local n=0
  CryAction.SaveXML=function(def,out,data)
   eq(def,view_dir..'/camera-layout.xml');writes[out]=data.sample
   if out==view_dir..'/projectile-reply.xml'then
    n=n+1;if fault=='throw'then error('write failed')end
    if fault=='false'then return false end
    if fault=='truthy'then return 1 end
    return nil
   end
   return true
  end
  eq(send(B,'blast','{}'),false);eq(send(A,'../blast','{}'),false)
  eq(send(A,'blast',string.rep('x',4001)),false)
  if fault=='missing'then CryAction.SaveXML=nil end
  eq(send(A,'projectile','{"seq":1}'),false)
  if fault=='missing'then CryAction.SaveXML=function(_,out,data)writes[out]=data.sample;return true end end
  eq(send(A,'projectile','{"seq":2}'),false);eq(n,fault=='missing' and 0 or 1)
  eq(send(A,'blast','{"seq":3}'),true);eq(writes[view_dir..'/blast-reply.xml'],'{"seq":3}')
  eq(MineCome.GameplayMovementSample(A,1,true),true)
  assert(writes[view_dir..'/camera-reply.xml']:find('"seq":1,',1,true))
  f:finishPerspective();eq(send(A,'blast','{}'),false)
 end
end)

test('camera XML preserves logged JSON exactly and leaves other events on the log',function()
 local function sample(f)
  eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
  eq(MineCome.GameplayMovementSample(A,8,true),true)
 end
 local reference=perspective_fixture();reference:beginPerspective();sample(reference)
 local expected=reference.logs[#reference.logs]:sub(#'[MineComeGameplayMovement] '+1)
 reference:finishPerspective()
 local f=perspective_fixture();local captured={}
 CryAction.SaveXML=function(definition,output,data)
  captured[#captured+1]={definition=definition,output=output,sample=data.sample};return true
 end
 eq(f:beginPerspective(),true);eq(#captured,0);f:lastReason('ready')
 local count=#f.raw_logs
 eq(MineCome.GameplayMovementViewChannel(A,view_dir),true);sample(f)
 eq(#captured,1);eq(#f.raw_logs,count);eq(captured[1].sample,expected)
 eq(captured[1].definition,view_dir..'/camera-layout.xml');eq(captured[1].output,view_dir..'/camera-reply.xml')
 eq(MineCome.GameplayMovementSample(A,9,true),true);eq(#captured,2);eq(#f.raw_logs,count)
 assert(captured[2].sample:find('"seq":9,',1,true))
 f:finishPerspective();f:lastReason('explicit_stop');eq(#captured,2)
end)
test('failed or missing XML binding logs the original view and disables further writes',function()
 for _,fault in ipairs({'missing','throw','false','nil','truthy'})do
  local f=perspective_fixture();f:beginPerspective()
  local attempts,written=0,nil
  if fault~='missing' then CryAction.SaveXML=function(_,_,data)
   attempts=attempts+1;written=data.sample
   if fault=='throw' then error('write refused')elseif fault=='false' then return false elseif fault=='truthy' then return 1 end
  end end
  eq(MineCome.GameplayMovementViewChannel(A,view_dir),true)
  eq(f:pose(1,0,1,2,3,1),true);f:fire('tick',.01)
  local count=#f.raw_logs
  local ok,why=MineCome.GameplayMovementSample(A,7,true);eq(ok,true);eq(why,'camera_pending');eq(attempts,0)
  f:fire('tick',.01);eq(#f.raw_logs,count+2);eq(f.raw_logs[#f.raw_logs],'[MineComeGameplayViewFlush] '..A)
  if written then eq(f.logs[#f.logs],'[MineComeGameplayMovement] '..written)end
  eq(attempts,fault=='missing' and 0 or 1)
  CryAction.SaveXML=function()attempts=attempts+1;return true end
  eq(MineCome.GameplayMovementSample(A,8,true),true);eq(attempts,fault=='missing' and 0 or 1)
  eq(#f.raw_logs,count+4);assert(f.logs[#f.logs]:find('"seq":8,',1,true));f:finishPerspective()
 end
end)
test('perspective is explicit and initial first person remains camera-write free',function()
 local f=perspective_fixture();eq(MineCome.GameplayMovementBegin(A,1000,-10,10,-10,10,-10,10,false,'true'),false)
 eq(f:beginPerspective(),true);eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
 eq(MineCome.GameplayMovementSample(A,1,true),true);assert(f.logs[#f.logs]:find('"perspective":0',1,true));eq(f.camera_writes,0);eq(f.resets,0);f:finishPerspective()
 f=fixture();f:begin();eq(f:pose(1,0,1,2,3,1),false);f:lastReason('perspective_request_invalid')
 for _,mode in ipairs({-1,3,1.5,'1'})do f=perspective_fixture();f:beginPerspective();eq(f:pose(1,0,1,2,3,mode),false);eq(f.camera_writes,0)end
end)
local function distant_resume()
 local f=perspective_fixture();local head=player.actor.GetHeadPos;local old=head()
 player.actor.GetHeadPos=function()return copy(old)end
 eq(f:beginPerspective(true),true);eq(f:pose(41,0,5.23,5.69,4.4,0),true);f:fire('tick',.01)
 eq(f.writes,1);return f,head,old
end
test('distant first-person save uses the relocated native camera while head readback catches up',function()
 local f,head,old=distant_resume()
 f:fire('tick',.02);eq(MineCome.GameplayMovementSample(A,1,true),true)
 eq(f.last_aim.origin.x,f.position.x);eq(f.last_aim.origin.z,6)
 eq(MineCome.GameplayMovementCombatView(A).origin.x,f.position.x);eq(f.camera_writes,0)
 player.actor.GetHeadPos=head;f:fire('tick',.02)
 player.actor.GetHeadPos=function()return old end;f:fire('tick',.01)
 f:lastReason('head_camera_unavailable')
end)
test('startup head allowance is time bounded and rejects unrelated positions or camera changes',function()
 for _,failure in ipairs({'expired','unrelated','lost','camera','velocity'}) do
  local f,head,old=distant_resume()
  if failure=='unrelated' then old.x=old.x+1
  elseif failure=='lost' then player.actor.GetHeadPos=function()return nil end
  elseif failure=='camera' then System.GetViewCameraPos=function()local v=head();v.x=v.x+1;return v end
  elseif failure=='velocity' then f.velocity.x=.21 end
  f:fire('tick',failure=='expired' and .26 or .01)
  f:lastReason(failure=='velocity' and 'native_input_or_velocity' or 'head_camera_unavailable')
  eq(f:activeTimers(),0);eq(f.writes,1);eq(f.camera_writes,0)
 end
end)
test('verified downward write accepts only a matching previous head and translated native camera',function()
 for _,fault in ipairs({'none','delayed','unrelated','camera','expired','missing','unmarked'})do
  local f=perspective_fixture();eq(f:beginPerspective(true),true)
  eq(f:pose(1,0,1,2,3,0),true);f:fire('tick',.01)
  local head=player.actor.GetHeadPos;local before=head()
  player.actor.GetHeadPos=function()return copy(before)end
  eq(MineCome.GameplayMovementPose(A,2,100,1,2,.65,0,1,nil,nil,nil,nil,nil,1.62,false,fault~='unmarked'),true)
  f:fire('tick',.11)
  if fault=='delayed' then before.z=before.z-.589
  elseif fault=='unrelated' then before.x=before.x+1
  elseif fault=='camera' then System.GetViewCameraPos=function() local v=head();v.x=v.x+1;return v end
  elseif fault=='missing' then player.actor.GetHeadPos=function()return nil end end
  f:fire('tick',fault=='expired' and .26 or .01)
  if fault=='none' or fault=='delayed' then
   eq(MineCome.GameplayMovementSample(A,1,true),true)
   assert(math.abs(f.last_aim.origin.z-2.25)<.001)
   player.actor.GetHeadPos=head;f:fire('tick',.01)
   eq(MineCome._gameplay_movement.active.resume_head,nil)
   f:finishPerspective()
  else f:lastReason('head_camera_unavailable') end
 end
end)
test('grounded repeats can precede the last interpolated landing frame',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(MineCome.GameplayMovementPose(A,1,0,1,2,3,0,1,nil,nil,nil,nil,nil,1.62,false,true),true)
 f:fire('tick',.01)
 local head=player.actor.GetHeadPos;local before=head()
 player.actor.GetHeadPos=function()return copy(before)end
 eq(f:pose(2,50,1,2,.8,0,1,1.62,false),true)
 f:fire('tick',.045)
 eq(f:pose(3,100,1,2,.8,0,1,1.62,false),true)
 f:fire('tick',.03)
 eq(f:pose(4,150,1,2,.8,0,1,1.62,false),true)
 f:fire('tick',.03)
 eq(MineCome.GameplayMovementSample(A,1,true),true)
 assert(math.abs(f.last_aim.origin.z-2.4)<.001)
 player.actor.GetHeadPos=head;f:finishPerspective()
end)
test('extended pitch keeps yaw, aim, attack and actual camera together across both caps',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 local sequence=0
 local function look(pitch,mode,eye)
  sequence=sequence+1
  local a=math.rad(pitch);f.look={x=.6*math.cos(a),y=.8*math.cos(a),z=math.sin(a)}
  eq(f:pose(sequence,sequence*50,1,2,3,mode or 0,1,eye or 1.62,eye==.4),true)
  f:fire('tick',.01);f:fire('tick',.01);f:fire('tick',.01)
  local ok,why=MineCome.GameplayMovementSample(A,sequence,true);eq(ok,true);eq(why,'sampled')
  local d=System.GetViewCameraDir();local xy=math.sqrt(d.x*d.x+d.y*d.y)
  assert(xy>.0005 and math.abs(d.x/xy-.6)<.00001 and math.abs(d.y/xy-.8)<.00001)
  local attack=MineCome.GameplayMovementCombatView(A)
  assert(math.abs(attack.direction.z-d.z)<.000001)
  assert(math.abs(f.last_aim.direction.z/4.5-d.z)<.000001)
  return math.deg(math.atan2(d.z,xy))
 end
 for _,sign in ipairs({-1,1})do
  local cap=sign==-1 and 68 or 80;local previous=-1
  for n=0,cap do
   local pitch=look(n*sign)*sign
   assert(pitch>previous and pitch-previous<2 and pitch<=89.951)
   if n<=30 then assert(math.abs(pitch-n)<.001)end
   previous=pitch
  end
  assert(math.abs(previous-89.95)<.001)
  assert(math.abs(look(sign*cap,1)*sign-89.95)<.001)
  assert(math.abs(look(sign*cap,0,.4)*sign-89.95)<.001)
  assert(math.abs(look(28,0,1.62)-28)<.001)
  assert(math.abs(look(0))<.001);eq(f.camera,nil)
 end
 f:finishPerspective()
end)
-- Recorded in 6624da59e3474625a44f619bcb40f8d8 and 7c0e6946bd364ef79ed138a8c6854213.
-- A fresh Begin can see the low head already, or it may settle there on
-- release of the steep camera used to place the first circuit lamp.
local function low_head_fixture(initial)
 local f=perspective_fixture();f.height=initial or 1.144
 local function head()return{x=f.position.x-.024,y=f.position.y+.133,z=f.position.z+f.height}end
 player.actor.GetHeadPos=head
 System.GetViewCameraPos=function()return f.camera and copy(f.camera.position) or head()end
 function f:stand(seq)
  eq(self:pose(seq,(seq-1)*50,self.position.x,self.position.y,self.position.z,0,1,1.62,false),true)
  self:fire('tick',.05)
 end
 return f
end
test('a standing player with a persistently low KCD head gets verified eye and aim together',function()
 local f=low_head_fixture();eq(f:beginPerspective(true),true)
 for i=1,8 do f:stand(i)end
 assert(f.camera_writes>0);eq(f.writes,0)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'sampled')
 eq(f.last_aim.origin.z,4.62);eq(f.last_aim.origin.x,1);eq(f.last_aim.origin.y,2)
 eq(f.camera.position.z,4.62);eq(MineCome.GameplayMovementCombatView(A).origin.z,4.62)
 -- A corrected view follows actual feet, including after a glide, even
 -- when GetHeadPos stops following SetViewCamera.
 local native_head=player.actor.GetHeadPos;local frozen=native_head()
 player.actor.GetHeadPos=function()return f.camera and copy(frozen) or native_head()end
 eq(f:pose(9,400,1.2,2,3,0,1,.4,true),true)
 f:fire('tick',.1);f:fire('tick',.01)
 eq(MineCome.GameplayMovementSample(A,2,true),true);eq(f.last_aim.origin.z,3.4)
 for i=10,12 do f:stand(i)end
 eq(MineCome.GameplayMovementSample(A,3,true),true);eq(f.last_aim.origin.z,4.62)
 assert(math.abs(f.last_aim.origin.x-1.2)<.0001)
 f:finishPerspective();f:lastReason('explicit_stop');eq(f.camera,nil);eq(f.body_visible,true)
end)
test('an uphill landing restores standing eye, combat and aim from a sustained intermediate head height',function()
 local f=low_head_fixture(1.606);eq(f:beginPerspective(true),true)
 for i=1,3 do f:stand(i)end
 eq(f:pose(4,150,1,2,3,1,1,.4,true),true);f:fire('tick',.03);f:fire('tick',.02)
 assert(f.camera)
 -- Height observed after the boosted landing in 270a360f.
 f.height=1.396637
 for i=5,15 do f:stand(i)end
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'sampled')
 eq(f.last_aim.origin.z,4.62);eq(MineCome.GameplayMovementCombatView(A).origin.z,4.62)
 eq(f.camera.position.z,4.62);eq(f.writes,0)
 f:finishPerspective();eq(f.camera,nil);eq(f.body_visible,true)
end)
test('standing eye ignores mild native offsets, short dips and real Minecraft crouching',function()
 local f=low_head_fixture(1.52);eq(f:beginPerspective(true),true)
 for i=1,6 do f:stand(i)end
 f.height=1.397;f:stand(7);f.height=1.52
 for i=8,14 do f:stand(i)end
 eq(f.camera_writes,0)
 f.height=1.397
 for i=15,18 do eq(f:pose(i,(i-1)*50,1,2,3,0,1,1.27,false),true);f:fire('tick',.05)end
 eq(f.camera.position.z,4.27)
 f.height=1.52
 for i=19,25 do f:stand(i)end
 eq(f.camera,nil);f:finishPerspective()
end)
test('an already steep camera cannot reuse a low Begin offset after standing height arrives',function()
 local f=low_head_fixture();local pitch=math.rad(-38)
 f.look={x=0,y=math.cos(pitch),z=math.sin(pitch)}
 eq(f:beginPerspective(true),true);f:fire('tick',.02);f:fire('tick',.02)
 assert(f.camera);eq(f.camera.position.z,4.144)
 eq(f:pose(1,0,1,2,3,0,1,1.62,false),true)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'camera_pending')
 eq(f.last_aim,nil);eq(MineCome.GameplayMovementCombatView(A),nil)
 f:fire('tick',.01);eq(f.last_aim,nil)
 f:fire('tick',.01);eq(f.last_aim.origin.z,4.62);eq(f.camera.position.z,4.62)
 eq(MineCome.GameplayMovementCombatView(A).origin.z,4.62)
 f:finishPerspective();eq(f.resets,1);eq(f.body_visible,true)
end)
test('releasing steep pitch after a flight preserves alignment with a lower native stance',function()
 local f=low_head_fixture(1.606);eq(f:beginPerspective(true),true)
 local function pitch(degrees) local a=math.rad(degrees);f.look={x=0,y=math.cos(a),z=math.sin(a)} end
 pitch(-38);for i=1,4 do f:stand(i)end
 assert(f.camera);eq(MineCome.GameplayMovementSample(A,1,true),true);eq(f.last_aim.origin.z,4.606)
 f.height=1.146;pitch(-26.64)
 for i=5,13 do f:stand(i)end
 local ok,why=MineCome.GameplayMovementSample(A,2,true);eq(ok,true);eq(why,'sampled')
 eq(f.last_aim.origin.z,4.62);eq(System.GetViewCameraPos().z,4.62)
 assert(math.abs(f.last_aim.direction.z/4.5-f.look.z)<.00001)
 eq(f.resets,1);f:finishPerspective();eq(f.resets,2);eq(f.body_visible,true)
end)
test('a brief dip, absent Minecraft height or an unrelated camera cannot take standing control',function()
 local f=low_head_fixture(1.6);eq(f:beginPerspective(true),true)
 for i=1,3 do f:stand(i)end
 f.height=1.144;f:stand(4);f.height=1.6;f:stand(5);eq(f.camera_writes,0)
 f.height=1.144
 for i=6,10 do eq(f:pose(i,(i-1)*50,1,2,3,0),true);f:fire('tick',.05)end
 eq(f.camera_writes,0)
 System.GetViewCameraPos=function()return{x=1,y=2,z=4.6}end
 for i=11,16 do f:stand(i)end
 eq(f.camera_writes,0);f:finishPerspective()
end)
test('a low-head correction with missing camera readback never grants an aim',function()
 local f=low_head_fixture();eq(f:beginPerspective(true),true);f.drop_camera=true
 for i=1,6 do f:stand(i)end
 assert(f.camera_writes>0)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'camera_pending')
 eq(f.last_aim,nil);eq(MineCome.GameplayMovementCombatView(A),nil)
 for i=7,14 do
  if MineCome._gameplay_movement.active.stopping then break end
  f:stand(i)
 end
 assert(MineCome._gameplay_movement.active.stopping);eq(f.last_aim,nil)
 f:fire('cleanup',.05);f:lastReason('camera_readback_expired');eq(f.body_visible,true)
end)
test('a lost standing camera stops cleanly and the next session recalibrates from native head',function()
 local f=low_head_fixture();eq(f:beginPerspective(true),true)
 for i=1,7 do f:stand(i)end
 assert(f.camera);local current=System.GetViewCameraPos
 System.GetViewCameraPos=function()return nil end
 eq(MineCome.GameplayMovementCombatView(A),nil)
 local ok,why=MineCome.GameplayMovementSample(A,1,true)
 eq(ok,false);eq(why,'camera_unavailable');eq(f.last_aim,nil)
 System.GetViewCameraPos=current
 f:fire('cleanup',.05);f:lastReason('camera_unavailable')
 eq(f.camera,nil);eq(f.body_visible,true);eq(f:activeTimers(),0)
 local writes=f.camera_writes;f.height=1.6;eq(f:beginPerspective(true),true)
 for i=1,7 do f:stand(i)end
 eq(f.camera_writes,writes);eq(MineCome.GameplayMovementSample(A,1,true),true)
 eq(f.last_aim.origin.z,4.6);eq(f.last_aim.origin.y,2.133)
 f:finishPerspective();eq(f.resets,1)
end)
test('gliding first person owns exact Minecraft eye and waits for camera readback',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,.4,true),true)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'camera_pending')
 f:fire('tick',.01);eq(f.camera_writes,1);eq(f.clip_rays,0)
 f:fire('tick',.01);assert(math.abs(f.camera.position.z-3.4)<.000001)
 eq(f.camera.position.x,1);eq(f.camera.position.y,2)
 assert(math.abs(f.last_aim.origin.z-3.4)<.000001);eq(f.last_aim.origin.y,2)
 assert(f.logs[#f.logs]:find('"perspective":0',1,true));eq(MineCome.GameplayMovementCombatView(A).origin.z,3.4)
 eq(f:pose(2,50,1,2,3,0,1,.4000000059604645,true),true)
 ok,why=MineCome.GameplayMovementSample(A,2,true);eq(ok,true);eq(why,'sampled')
 eq(f:pose(3,100,1,2,3,0,1,1.27,false),true)
 ok,why=MineCome.GameplayMovementSample(A,3,true);eq(ok,true);eq(why,'camera_pending')
 f:fire('tick',.01);f:fire('tick',.01);assert(math.abs(f.last_aim.origin.z-4.27)<.000001)
 eq(f:pose(4,200,1,2,3,0,1,1.62,false),true)
 ok,why=MineCome.GameplayMovementSample(A,4,true);eq(ok,true);eq(why,'camera_pending')
 f:fire('tick',.01);f:fire('tick',.01);f:fire('tick',.01)
 eq(f.camera,nil);eq(f.last_aim.origin.z,4.6)
 local writes=f.camera_writes;f:fire('tick',.01);eq(f.camera_writes,writes);f:finishPerspective()
end)

test('a new Elytra camera after crouch and a long standing interval gets a fresh readback lease',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,0,1,1.27,false),true)
 f:fire('tick',.01);f:fire('tick',.01)
 eq(f:pose(2,50,1,2,3,0,1,1.62,false),true)
 f:fire('tick',.01);f:fire('tick',.01);eq(f.camera,nil)
 for i=3,12 do
  eq(f:pose(i,(i-1)*50,1,2,3,0,1,1.62,false),true)
  f:fire('tick',.05)
 end
 eq(f:pose(13,600,1,2,3,0,1,.4,true),true)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'camera_pending')
 f:fire('tick',.01);assert(not MineCome._gameplay_movement.active.stopping,MineCome._gameplay_movement.active.stop_reason)
 f:fire('tick',.01)
 assert(f.last_aim and math.abs(f.last_aim.origin.z-3.4)<.000001,'new glide view did not activate')
 eq(MineCome._gameplay_movement.active.sequence,13);f:finishPerspective()
end)
test('gliding third person camera and aim share the Minecraft eye height',function()
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,1,1,.4,true),true);f:fire('tick',.01);f:fire('tick',.01)
 eq(MineCome.GameplayMovementSample(A,1,true),true)
 assert(math.abs(f.camera.position.z-3.4)<.000001);eq(f.camera.position.y,-.5)
 assert(math.abs(f.last_aim.origin.z-3.4)<.000001);eq(f.last_aim.origin.y,2)
 f:finishPerspective()
end)

test('third back acknowledges only actual deferred camera and keeps eye aiming',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01)
 eq(f.camera_writes,1);eq(f.clip_rays,5)
 local logs=#f.logs;local ok,result=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(result,'camera_pending');eq(#f.logs,logs)
 f:fire('tick',.01);assert(f.logs[#f.logs]:find('"perspective":1',1,true),f.logs[#f.logs]);eq(f.camera.position.y,-.5)
 eq(f.last_aim.origin.y,2);eq(f.last_aim.origin.z,4.6);eq(f.last_aim.direction.y,4.5)
 f:finishPerspective();f:lastReason('explicit_stop');assert(f.logs[#f.logs]:find('"camera_restored":true',1,true))
end)

test('timer camera receipt is immediately delimited without a second host request',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01)
 local logger=System.LogAlways;local pending,visible=nil,{}
 -- Model the actual line reader: the last LogAlways record remains an
 -- unterminated tail until another record arrives, even from a later timer.
 System.LogAlways=function(line)
  if pending then visible[#visible+1]=pending end;pending=line;logger(line)
 end
 local count=#f.logs;local ok,why=MineCome.GameplayMovementSample(A,7,true)
 eq(ok,true);eq(why,'camera_pending');eq(#visible,0);eq(#f.logs,count)
 f:fire('tick',.01)
 eq(#visible,1);eq(#f.logs,count+1);eq(visible[1],f.logs[#f.logs])
 assert(visible[1]:find('"run":"'..A..'"',1,true));assert(visible[1]:find('"event":"view"',1,true))
 assert(visible[1]:find('"seq":7,',1,true));assert(visible[1]:find('"sampled_engine_seconds":'..string.format('%.17g',f.time),1,true))
 eq(pending,'[MineComeGameplayViewFlush] '..A);eq(MineCome._gameplay_movement.active.pending_view,nil)
 eq(MineCome._gameplay_movement.active.view_sequence,7);eq(f.writes,0)
 f:fire('tick',.01);eq(#f.logs,count+1);f:finishPerspective()
end)

test('failed camera delimiter does not duplicate or renew an emitted receipt',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01)
 local logger=System.LogAlways;local attempts=0
 System.LogAlways=function(line)
  if line:find('[MineComeGameplayViewFlush]',1,true) then attempts=attempts+1;error('marker unavailable')end
  logger(line)
 end
 eq(MineCome.GameplayMovementSample(A,9,true),true);local count=#f.logs
 f:fire('tick',.01);eq(attempts,1);eq(#f.logs,count+1)
 local receipt=f.logs[#f.logs];eq(MineCome._gameplay_movement.active.pending_view,nil)
 f:fire('tick',.01);eq(attempts,1);eq(f.logs[#f.logs],receipt)
 f:finishPerspective()
end)
test('independent native yaw pitch drives camera while front retains natural movement forward',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
 f.look={x=.8,y=0,z=.6};f:pose(2,50,1,2,3,2);f:fire('tick',.01);f:fire('tick',.01)
 eq(MineCome.GameplayMovementSample(A,2,true),true);local line=f.logs[#f.logs]
 assert(line:find('"perspective":2',1,true),line);assert(line:find('"forward":{"x":0.8',1,true) or line:find('"forward":{"x":0.800000',1,true),line)
 assert(f.camera.direction.x<-.79);assert(f.last_aim.direction.x< -3.59);eq(f.last_aim.origin.x,1)
 f:finishPerspective();eq(f.writes,0)
end)
test('camera corner rays clip displacement and malformed clipping collapses to eye',function()
 for _,bad in ipairs({false,true})do
  local f=perspective_fixture();f.clip_distance=.7;f.bad_clip=bad;f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
  assert(math.abs(f.camera.position.y-(bad and 2 or 1.45))<.000001);eq(MineCome.GameplayMovementSample(A,1,true),true);f:finishPerspective()
 end
end)
test('return to first person waits for current head readback and releases override',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
 f:pose(2,50,1,2,3,0);f:fire('tick',.01);local ok,result=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(result,'camera_pending')
 f:fire('tick',.01);f:fire('tick',.01);assert(f.logs[#f.logs]:find('"perspective":0',1,true),f.logs[#f.logs]);eq(f.camera,nil)
 local resets=f.resets;f:finishPerspective();eq(f.resets,resets)
end)
test('camera lease loss and partial write failure restore before terminal receipt',function()
 for _,write_error in ipairs({false,true})do
  local f=perspective_fixture();f:beginPerspective();f.camera_error=write_error;f:pose(1,0,1,2,3,1);f:fire('tick',.01)
  if not write_error then f:fire('tick',.401)end
  assert(MineCome._gameplay_movement.active.stopping);f:fire('cleanup',.05);eq(MineCome._gameplay_movement.active,nil);eq(f.camera,nil);eq(f:activeTimers(),0)
  f:lastReason(write_error and 'camera_write_failed' or 'source_lease_expired')
 end
end)
test('reset retries are bounded and failed camera readback never acknowledges new mode',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01);f.reset_errors=9;f:finishPerspective();eq(f.resets,3);f:lastReason('camera_restore_failed:explicit_stop')
 f=perspective_fixture();f.drop_camera=true;f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);MineCome.GameplayMovementSample(A,1,true)
 f:fire('tick',.26);f:fire('cleanup',.05);eq(MineCome._gameplay_movement.active,nil);f:lastReason('camera_readback_expired')
 for _,line in ipairs(f.logs)do assert(not line:find('"event":"view"',1,true),line)end
end)
test('an immediate new sample supersedes an older pending camera read',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005)
 local ok,why=MineCome.GameplayMovementSample(A,1,true);eq(ok,true);eq(why,'camera_pending')
 f.camera=f.pending_camera;f.pending_camera=nil
 ok,why=MineCome.GameplayMovementSample(A,2,false);eq(ok,true);eq(why,'sampled')
 local count=#f.logs;f:fire('tick',.005)
 eq(#f.logs,count);eq(f.last_aim,nil);eq(MineCome._gameplay_movement.active.pending_view,nil)
 f:finishPerspective()
end)
test('delayed camera readback matches its original eye and mode amid newer mouse requests',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005)
 local old=f.pending_camera;f.pending_camera=nil;f.look={x=1,y=0,z=0};f:pose(2,10,1,2,3,2);f:fire('tick',.005)
 f.pending_camera=nil;f.camera=old;eq(MineCome.GameplayMovementSample(A,1,true),true)
 local line=f.logs[#f.logs];assert(line:find('"perspective":1',1,true),line);assert(line:find('"forward":{"x":0,"y":1,"z":0}',1,true),line)
 eq(f.last_aim.origin.y,2);eq(f.last_aim.direction.y,4.5)
 for i=1,20 do f:fire('tick',.001)end
 assert(#MineCome._gameplay_movement.active.camera_requests<=16);f:finishPerspective()
end)
test('high frequency ticks do not exhaust reset retries before delayed normal view',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005);f:fire('tick',.005)
 f:pose(2,20,1,2,3,0);f:fire('tick',.001);eq(f.resets,1)
 for i=1,8 do f.pending_camera=nil;f:fire('tick',.005)end
 eq(f.resets,1);assert(MineCome._gameplay_movement.active);f.pending_camera=false;f:fire('tick',.005)
 eq(MineCome._gameplay_movement.active.camera_owned,false);f:finishPerspective();eq(f.resets,1)
end)
test('character render stays suppressed from begin across every camera mode until cleanup',function()
 local f=perspective_fixture();f:beginPerspective();eq(#f.body_draws,1);eq(f.body_draws[1],0)
 assert(f.logs[#f.logs]:find('"body_hidden":true',1,true));eq(f.body_visible,false)
 f:pose(1,0,1,2,3,1);f:fire('tick',.005);eq(f.body_visible,false);eq(f.body_draws[2],0);f:fire('tick',.005);eq(#f.body_draws,2)
 f:pose(2,20,1,2,3,0);f:fire('tick',.005);eq(f.body_visible,false)
 f.body_visible=true;f:fire('tick',.005);eq(f.body_visible,false)
 f:pose(3,40,1,2,3,2);f:fire('tick',.005);eq(f.body_visible,false);f:fire('tick',.005);f:finishPerspective();eq(f.body_visible,true)
 for i=1,#f.body_draws-1 do eq(f.body_draws[i],0) end
 eq(f.body_draws[#f.body_draws],1)
 assert(f.logs[#f.logs]:find('"body_restore_dispatched":true',1,true),f.logs[#f.logs]);eq(f.writes,0)
end)
test('first person reasserts a refreshed slot and releases it on timeout without a camera override',function()
 local f=perspective_fixture();eq(f:beginPerspective(),true)
 f:fire('tick',.99);eq(#f.body_draws,1);f.body_visible=true
 f:fire('tick',.02);eq(f.body_visible,false);eq(#f.body_draws,2)
 f:fire('tick',12);f:lastReason('first_pose_timeout');eq(f.body_visible,true);eq(f:activeTimers(),0)
 eq(f.camera_writes,0);eq(f.resets,0)
 f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.401)
 f:lastReason('source_lease_expired');eq(f.body_visible,true);eq(f:activeTimers(),0)
end)
test('body slot validation and partial hide failures never leave an owned hidden slot',function()
 local f=perspective_fixture();player.IsSlotCharacter=function()return false end;eq(f:beginPerspective(),false);eq(#f.body_draws,0)
 f=perspective_fixture();f.body_hide_error=true;eq(f:beginPerspective(),false);eq(f.body_visible,true)
 f:lastReason('body_hide_failed');eq(f:activeTimers(),0)
 f=perspective_fixture();f:beginPerspective();f.body_hide_error=true;f:pose(1,0,1,2,3,1);f:fire('tick',.005)
 eq(f.body_visible,true);eq(MineCome._gameplay_movement.active,nil);f:lastReason('body_hide_failed');eq(f.camera_writes,0)
 f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005);f:fire('tick',.005);f.body_restore_error=true;f:finishPerspective()
 f:lastReason('body_restore_failed:explicit_stop');assert(f.logs[#f.logs]:find('"body_restore_dispatched":false',1,true),f.logs[#f.logs])
end)
test('slot-only cleanup never takes a replacement actor or claims a camera reset when the timer fails',function()
 local f=perspective_fixture();eq(f:beginPerspective(),true);f.fail_timer=f.serial+1
 local changed=0
 player={id=18,DrawSlot=function()changed=changed+1 end}
 MineCome.GameplayMovementEnd(A)
 f:lastReason('camera_or_body_restore_unverified:explicit_stop')
 local last=MineCome._gameplay_movement.last
 eq(changed,0);eq(f.resets,0);eq(#f.body_draws,1);eq(f:activeTimers(),0)
 assert(last.body_restore_needed and not last.camera_owned and not last.camera_restored)
end)
test('unresolved camera or body cleanup blocks both legacy and perspective begin without writes',function()
 for _,failure in ipairs({'camera','body'})do
  local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005);f:fire('tick',.005)
  if failure=='camera' then f.reset_errors=9 else f.body_restore_error=true end
  f:finishPerspective();f:lastReason(failure..'_restore_failed:explicit_stop')
  local previous=MineCome._gameplay_movement.last
  assert(previous.camera_owned or previous.body_restore_needed)
  local serial,writes,resets,draws,logs=f.serial,f.camera_writes,f.resets,#f.body_draws,#f.logs
  local ok,reason=f:begin(B);eq(ok,false);eq(reason,'prior_cleanup_incomplete')
  ok,reason=f:beginPerspective();eq(ok,false);eq(reason,'prior_cleanup_incomplete')
  eq(MineCome._gameplay_movement.active,nil);eq(MineCome._gameplay_movement.last,previous)
  eq(f.serial,serial);eq(f.camera_writes,writes);eq(f.resets,resets);eq(#f.body_draws,draws);eq(#f.logs,logs);eq(f:activeTimers(),0)
 end
end)
test('successful perspective cleanup permits later legacy and perspective sessions',function()
 for _,perspective in ipairs({false,true})do
  local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.005);f:fire('tick',.005);f:finishPerspective()
  f:lastReason('explicit_stop');eq(MineCome._gameplay_movement.last.camera_owned,false);eq(MineCome._gameplay_movement.last.body_restore_needed,false)
  if perspective then eq(f:beginPerspective(),true);f:finishPerspective()
  else eq(f:begin(B),true);eq(MineCome.GameplayMovementEnd(B),true)end
  eq(f:activeTimers(),0);eq(f.body_visible,true);eq(f.camera,nil)
 end
end)
local function pack_box(q)local t={};for _,n in ipairs(q)do t[#t+1]=string.format('%04x',(n*16)%65536)end;return table.concat(t)end
test('Explore camera rebases a distant wall and refuses mismatched origins and endpoints',function()
 local f=perspective_fixture();f.position={x=8193,y=8194,z=3}
 eq(MineCome.GameplayMovementBegin(A,86400000,-8195.69,8195.69,-8195.69,8195.69,-57,317,true,true),true)
 local wall=pack_box({.5,4,-1,1.5,5,0})
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,8192.5,8192,0,true,wall),false)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,8192,8192,1,true,wall),false)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,8192,8192,0,true,''),false)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,8192,8192,0,true,pack_box({4,4,-1,5,5,0})),false)
 eq(MineCome.GameplayCameraGeometry(A,2,1,1,8192,8192,0,true,wall),true)
 eq(f:pose(1,0,8193,8194,3,1,2),true);f:fire('tick',.01);f:fire('tick',.01)
 assert(math.abs(f.camera.position.y-8193.15)<.000001,tostring(f.camera.position.y))
 -- A well-formed but distant packet cannot authorize a free orbit.
 eq(MineCome.GameplayCameraGeometry(A,3,1,1,4096,8192,0,true,wall),true)
 eq(f:pose(2,100,8193,8194,3,1,3),true);f:fire('tick',.01);f:fire('tick',.01)
 eq(f.camera.position.y,8194);f:finishPerspective()
end)
test('owned camera volume clips full boxes and corners while preserving partial gaps',function()
 -- MC boxes map (x,y,z) to native (x,-z,y). Native eye is (1,2,4.6).
 for _,case in ipairs({
  {box={.5,4,-1,1.5,5,0},reach=.85},
  {box={1.1,4,-1,1.5,5,0},reach=.85},
  {box={.5,3,-1,1.5,4,0},reach=2.5},
  {box={.5,4,-2,1.5,5,-1},reach=0},
 }) do
  -- Quantized thin corner begins at 1.0625, intersecting the camera volume.
  if case.box[1]==1.1 then case.box[1]=1.0625 end
  local f=perspective_fixture();f:beginPerspective()
  eq(MineCome.GameplayCameraGeometry(A,2,1,1,0,0,0,true,pack_box(case.box)),true)
  eq(f:pose(1,0,1,2,3,1,2),true);f:fire('tick',.01);f:fire('tick',.01)
  assert(math.abs(f.camera.position.y-(2-case.reach))<.000001,tostring(f.camera.position.y));f:finishPerspective()
 end
end)
test('owned geometry is atomic and new incomplete generation collapses camera until commit',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1,2);f:fire('tick',.01);f:fire('tick',.01);eq(f.camera.position.y,2)
 local far=pack_box({5,5,5,6,6,6});local wall=pack_box({.5,4,-1,1.5,5,0})
 eq(MineCome.GameplayCameraGeometry(A,2,1,2,0,0,0,true,far),true)
 f:fire('tick',.01);f:fire('tick',.01);eq(f.camera.position.y,2)
 eq(MineCome.GameplayCameraGeometry(A,2,2,2,0,0,0,true,wall),true)
 f:fire('tick',.01);f:fire('tick',.01);assert(math.abs(f.camera.position.y-1.15)<.000001)
 f:pose(2,100,1,2,3,1,3);eq(MineCome.GameplayCameraGeometry(A,3,1,1,0,0,0,false,''),true)
 f:fire('tick',.01);f:fire('tick',.01);eq(f.camera.position.y,2)
 f:pose(3,150,1,2,3,1,4);eq(MineCome.GameplayCameraGeometry(A,4,1,1,0,0,0,true,''),true)
 f:fire('tick',.01);f:fire('tick',.01);eq(f.camera.position.y,-.5);f:finishPerspective()
end)
test('front orbit and native scenery take the nearest independently clipped distance',function()
 local f=perspective_fixture();f:beginPerspective();local wall=pack_box({.5,4,-4,1.5,5,-3})
 eq(MineCome.GameplayCameraGeometry(A,2,1,1,0,0,0,true,wall),true)
 f:pose(1,0,1,2,3,2,2);f:fire('tick',.01);f:fire('tick',.01)
 assert(math.abs(f.camera.position.y-2.85)<.000001)
 f.clip_distance=.5;f:fire('tick',.01);f:fire('tick',.01)
 assert(math.abs(f.camera.position.y-2.35)<.000001);f:finishPerspective()
end)
test('geometry rejects malformed replay and mixed chunks without partial commit',function()
 local f=perspective_fixture();f:beginPerspective();local wall=pack_box({.5,4,0,1.5,5,1})
 for _,packed in ipairs({'g',string.rep('0',24),wall..'a',string.rep(wall,33)})do eq(MineCome.GameplayCameraGeometry(A,2,1,1,0,0,0,true,packed),false)end
 eq(MineCome.GameplayCameraGeometry(B,2,1,1,0,0,0,true,wall),false)
 eq(MineCome.GameplayCameraGeometry(A,1,1,1,0,0,0,true,wall),false)
 eq(MineCome.GameplayCameraGeometry(A,3,1,2,0,0,0,true,wall),true)
 eq(MineCome.GameplayCameraGeometry(A,3,2,2,1,0,0,true,wall),false)
 eq(MineCome.GameplayCameraGeometry(A,3,2,2,0,0,0,true,wall),true)
 eq(MineCome.GameplayCameraGeometry(A,3,2,2,0,0,0,true,wall),false)
 eq(MineCome._gameplay_movement.active.camera_geometry.generation,3);eq(#MineCome._gameplay_movement.active.camera_geometry.boxes,2)
 eq(f:pose(1,0,1,2,3,1,3),true);eq(f:pose(2,100,1,2,3,1,2),false);f:lastReason('camera_geometry_generation_invalid')
end)
test('third person follows observed feet beyond frozen native head position',function()
 local f=perspective_fixture();local head=player.actor.GetHeadPos;local frozen=head()
 player.actor.GetHeadPos=function()return f.camera and copy(frozen) or head()end
 f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
 for i=2,42 do
  eq(f:pose(i,(i-1)*50,1+(i-1)*.1,2,3,1),true);f:fire('tick',.05)
  assert(MineCome._gameplay_movement.active and not MineCome._gameplay_movement.active.stopping)
 end
 f:fire('tick',.1);f:fire('tick',.01);eq(MineCome.GameplayMovementSample(A,1,true),true)
 assert(f.position.x-frozen.x>4);assert(math.abs(f.last_aim.origin.x-f.position.x)<.000001)
 assert(math.abs(f.camera.position.x-f.position.x)<.000001);eq(f.last_aim.origin.z,4.6)
 -- Reset still requires the actual normal head readback, not the derived eye.
 f:pose(43,2200,f.position.x,2,3,0);f:fire('tick',.01);f:fire('tick',.01);f:fire('tick',.01)
 eq(f.camera,nil);eq(MineCome.GameplayMovementSample(A,2,true),true)
 assert(f.logs[#f.logs]:find('"perspective":0',1,true),f.logs[#f.logs]);f:finishPerspective()
end)
test('captured local eye offset rotates with live yaw without tilting its height',function()
 local f=perspective_fixture();local function actual_head()return{x=f.position.x+.2,y=f.position.y+.1,z=f.position.z+1.6}end
 local frozen=actual_head();player.actor.GetHeadPos=function()return f.camera and copy(frozen) or actual_head()end
 local camera_pos=System.GetViewCameraPos;System.GetViewCameraPos=function()return f.camera and camera_pos() or actual_head()end
 f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
 f.look={x=.8,y=0,z=.6};f:pose(2,50,1.1,2,3,1);f:fire('tick',.1);f:fire('tick',.01)
 eq(MineCome.GameplayMovementSample(A,1,true),true)
 assert(math.abs(f.last_aim.origin.x-1.2)<.000001);assert(math.abs(f.last_aim.origin.y-1.8)<.000001);eq(f.last_aim.origin.z,4.6)
 assert(math.abs(f.camera.position.x-(1.2-2))<.000001);assert(math.abs(f.camera.position.z-3.1)<.000001)
 f:finishPerspective();f:lastReason('explicit_stop')
end)
test('derived eye preserves head baseline bounds and native velocity guards',function()
 local f=perspective_fixture();player.actor.GetHeadPos=function()return{x=1,y=2,z=6.01}end
 local ok,why=f:beginPerspective();eq(ok,false);eq(why,'perspective_api_unavailable');eq(f.camera_writes,0)
 f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,1);f:fire('tick',.01);f:fire('tick',.01)
 f.velocity.x=.21;f:fire('tick',.01);f:fire('cleanup',.05);f:lastReason('native_input_or_velocity')
end)
local function life_pose(seq,source,x,phase,epoch,from,mode)
 return MineCome.GameplayMovementPose(A,seq,source,x,2,3,mode or 0,1,phase,epoch,from,from and 2 or nil,from and 3 or nil)
end
local function lifecycle_count(f)
 local n=0;for _,line in ipairs(f.logs)do if line:find('"event":"lifecycle"',1,true)then n=n+1 end end;return n
end
test('fresh death freezes target and acknowledged epoch relocates once on native timer',function()
 for _,mode in ipairs({0,1,2})do
  local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,mode);f:fire('tick',.01);f:fire('tick',.01)
  -- A final alive publication can have been skipped by the file reader. The
  -- first dead target still passes the ordinary speed admission before freeze.
  eq(life_pose(2,100,1.1,'dead',1,nil,mode),true);f:fire('tick',.11);eq(lifecycle_count(f),1)
  eq(life_pose(3,200,1.1,'dead',1,nil,mode),true);f:fire('tick',.01);eq(lifecycle_count(f),1)
  local writes=f.writes;eq(life_pose(4,300,8,'respawn',1,1.1,mode),true);eq(f.writes,writes)
  eq(f.body_visible,false);f.body_visible=true
  f:fire('tick',.01);eq(f.position.x,8);eq(lifecycle_count(f),2)
  eq(f.body_visible,false);assert(f.logs[#f.logs]:find('"body_hidden":true',1,true))
  assert(f.logs[#f.logs]:find('"respawn_epoch":1',1,true));assert(f.logs[#f.logs]:find('"lifecycle":"respawn"',1,true))
  eq(life_pose(5,400,8,'respawn',1,1.1,mode),true);f:fire('tick',.01);eq(lifecycle_count(f),2)
  eq(f:pose(6,500,8.2,2,3,mode),true);f:fire('tick',.11);eq(f.position.x,8.2)
  f:finishPerspective()
 end
end)
test('death and respawn reject replay changed targets and missing acknowledgements',function()
 for _,scenario in ipairs({'skip_death','before_ack','changed_dead','changed_origin','outside','replayed_epoch','changed_respawn','resume_dead','speed_before_death','speed_after_respawn'})do
  local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
  local good
  if scenario=='skip_death' then good=life_pose(2,100,8,'respawn',1,1)
  elseif scenario=='speed_before_death' then good=life_pose(2,10,8,'dead',1)
  else
   eq(life_pose(2,100,1,'dead',1),true)
   if scenario~='before_ack' then f:fire('tick',.11)end
   if scenario=='before_ack' then good=life_pose(3,200,8,'respawn',1,1)
   elseif scenario=='changed_dead' then good=life_pose(3,200,1.1,'dead',1)
   elseif scenario=='changed_origin' then good=life_pose(3,200,8,'respawn',1,1.1)
   elseif scenario=='outside' then good=life_pose(3,200,11,'respawn',1,1)
   elseif scenario=='resume_dead' then good=f:pose(3,200,1,2,3,0)
   else
    eq(life_pose(3,200,8,'respawn',1,1),true);f:fire('tick',.01)
    if scenario=='changed_respawn' then good=life_pose(4,300,8.1,'respawn',1,1)
    elseif scenario=='speed_after_respawn' then good=f:pose(4,210,1,2,3,0)
    else eq(f:pose(4,300,8,2,3,0),true);good=life_pose(5,400,8,'dead',1)end
   end
  end
  eq(good,false);assert(MineCome._gameplay_movement.active==nil or MineCome._gameplay_movement.active.stopping)
 end
end)
test('fresh death permits waiting but stale death cannot renew native lease',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 eq(life_pose(2,100,1,'dead',1),true);f:fire('tick',.01)
 for i=3,15 do eq(life_pose(i,i*100,1,'dead',1),true);f:fire('tick',.1)end
 eq(lifecycle_count(f),1);eq(f.writes,0);f:fire('tick',.401);f:lastReason('source_lease_expired')
end)
test('failed native relocation produces no respawn acknowledgement',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 eq(life_pose(2,100,1,'dead',1),true);f:fire('tick',.11)
 eq(life_pose(3,200,8,'respawn',1,1),true);f.write_error=true;f:fire('tick',.01)
 eq(lifecycle_count(f),1);f:lastReason('position_write_failed')
end)
test('new death after acknowledged respawn survives a skipped ordinary publication',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 eq(life_pose(2,100,1,'dead',1),true);f:fire('tick',.11)
 eq(life_pose(3,200,8,'respawn',1,1),true);f:fire('tick',.01)
 eq(life_pose(4,300,8,'dead',2),true);f:fire('tick',.11);eq(lifecycle_count(f),3)
 eq(life_pose(5,400,1,'respawn',2,8),true);f:fire('tick',.01);eq(f.position.x,1);eq(lifecycle_count(f),4)
 f:finishPerspective()
end)
test('death heartbeats preserve interpolation until exact independently applied receipt',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 eq(life_pose(2,100,1.04,'dead',1),true);f:fire('tick',.02)
 eq(lifecycle_count(f),0);assert(f.position.x>1 and f.position.x<1.04)
 eq(life_pose(3,140,1.04,'dead',1),true);f:fire('tick',.04);eq(lifecycle_count(f),0)
 eq(life_pose(4,180,1.04,'dead',1),true);f:fire('tick',.05)
 eq(f.position.x,1.04);eq(lifecycle_count(f),1)
 assert(f.logs[#f.logs]:find('"seq":4',1,true));assert(f.logs[#f.logs]:find('"applied_seq":4',1,true))
 eq(life_pose(5,220,8,'respawn',1,1.04),true)
 -- Even another fresh respawn publication before its native tick must retain
 -- the one-use immediate relocation rather than becoming a new interpolation.
 eq(life_pose(6,260,8,'respawn',1,1.04),true);f:fire('tick',.01)
 eq(f.position.x,8);eq(lifecycle_count(f),2);f:finishPerspective()
end)
test('nearby setter readback cannot acknowledge a lifecycle target',function()
 local f=perspective_fixture();f:beginPerspective();f:pose(1,0,1,2,3,0);f:fire('tick',.01)
 local setter=player.SetWorldPos;player.SetWorldPos=function(self,v)setter(self,v);f.position.x=f.position.x+.00002 end
 eq(life_pose(2,100,1.04,'dead',1),true);f:fire('tick',.11)
 eq(lifecycle_count(f),0);assert(f.position.x~=1.04);f:finishPerspective()
end)
local function travel_fixture(mode)
 local f=perspective_fixture();eq(f:beginPerspective(true),true)
 eq(f:pose(1,0,1,2,3,mode or 0),true);f:fire('tick',.01);f:fire('tick',.01)
 return f
end
test('command travel freezes the admitted departure and applies one timer-owned arrival per epoch',function()
 for _,mode in ipairs({0,1,2})do
  local f=travel_fixture(mode)
  eq(life_pose(2,100,1.1,'depart',1,nil,mode),true);f:fire('tick',.04)
  eq(lifecycle_count(f),0);assert(f.position.x>1 and f.position.x<1.1)
  eq(life_pose(3,150,1.1,'depart',1,nil,mode),true);f:fire('tick',.07)
  eq(lifecycle_count(f),1);eq(f.position.x,1.1);assert(f.logs[#f.logs]:find('"lifecycle":"depart"',1,true))
  eq(life_pose(4,200,1.1,'depart',1,nil,mode),true);f:fire('tick',.01);eq(lifecycle_count(f),1)
  local writes=f.writes
  eq(life_pose(5,250,8,'arrive',1,1.1,mode),true);eq(life_pose(6,300,8,'arrive',1,1.1,mode),true)
  eq(f.writes,writes);f.body_visible=true;f:fire('tick',.01)
  eq(f.position.x,8);eq(f.writes,writes+1);eq(lifecycle_count(f),2);eq(f.body_visible,false)
  local line=f.logs[#f.logs];assert(line:find('"lifecycle":"arrive"',1,true));assert(line:find('"respawn_epoch":1',1,true))
  assert(line:find('"applied_seq":6',1,true));assert(line:find('"from":{"x":1.1',1,true));assert(line:find('"target":{"x":8',1,true))
  eq(life_pose(7,350,8,'arrive',1,1.1,mode),true);f:fire('tick',.01);eq(lifecycle_count(f),2);eq(f.writes,writes+1)
  eq(f:pose(8,400,8.2,2,3,mode),true);f:fire('tick',.11);eq(f.position.x,8.2)
  f:finishPerspective()
 end
end)
test('back-to-back travel and death share one epoch even across skipped ordinary poses',function()
 local f=travel_fixture();local x=1
 for epoch,phase in ipairs({'depart','depart','dead','depart','dead'})do
  local target=9-x;local seq=2*epoch
  eq(life_pose(seq,seq*100,x,phase,epoch),true);f:fire('tick',.11)
  eq(life_pose(seq+1,seq*100+50,target,phase=='dead' and 'respawn' or 'arrive',epoch,x),true);f:fire('tick',.01)
  eq(lifecycle_count(f),2*epoch);eq(f.writes,epoch);eq(f.position.x,target);x=target
 end
 f:finishPerspective()
end)
test('travel rejects unpaired, changed, replayed or premature poses without moving',function()
 for _,case in ipairs({
  {'arrive',1,1}, {'depart',1,1}, {'depart',0}, {'depart',1.5}, {'depart',1,nil,8},
 })do
  local f=travel_fixture()
  eq(life_pose(2,100,case[4] or 1,case[1],case[2],case[3]),false)
  eq(f.writes,0);eq(f:activeTimers(),0)
 end
 for _,case in ipairs({
  {'depart','respawn',1,1,8}, {'dead','arrive',1,1,8}, {'dead','depart',2,nil,1},
  {'depart','arrive',1,nil,8}, {'depart','arrive',1,1.00001,8}, {'depart','arrive',2,1,8},
  {'depart','arrive',1,1,11}, {'depart','depart',1,nil,1.01}, {'depart','depart',2,nil,1},
  {'depart','dead',1,nil,1}, {'depart',nil,nil,nil,1},
 })do
  local f=travel_fixture();eq(life_pose(2,100,1,case[1],1),true);f:fire('tick',.11)
  eq(life_pose(3,200,case[5],case[2],case[3],case[4]),false)
  eq(lifecycle_count(f),1);eq(f.writes,0);eq(f:activeTimers(),0)
 end
 for _,scenario in ipairs({'before_depart_ack','before_arrive_ack','new_epoch_too_soon','change_target','change_from',
   'repeat_dead','stale_depart','stale_after_ordinary','stale_after_respawn','resume_speed'})do
  local f=travel_fixture();local good
  local death=scenario=='stale_after_respawn'
  eq(life_pose(2,100,1,death and 'dead' or 'depart',3),true)
  if scenario=='before_depart_ack' then good=life_pose(3,200,8,'arrive',3,1)
  else
   f:fire('tick',.11);eq(life_pose(3,200,8,death and 'respawn' or 'arrive',3,1),true)
   if scenario=='before_arrive_ack' then good=f:pose(4,250,8,2,3,0)
   elseif scenario=='new_epoch_too_soon' then good=life_pose(4,250,8,'depart',4)
   else
    f:fire('tick',.01)
    if scenario=='change_target' then good=life_pose(4,250,8.01,'arrive',3,1)
    elseif scenario=='change_from' then good=life_pose(4,250,8,'arrive',3,1.01)
    elseif scenario=='repeat_dead' then good=life_pose(4,250,8,'dead',3)
    elseif scenario=='stale_depart' then good=life_pose(4,250,8,'depart',2)
    elseif scenario=='resume_speed' then good=f:pose(4,210,1,2,3,0)
    else eq(f:pose(4,250,8,2,3,0),true);good=life_pose(5,300,8,'depart',3)end
   end
  end
  eq(good,false);eq(f:activeTimers(),0);eq(f.writes,math.max(0,lifecycle_count(f)-1))
 end
end)
test('travel requires a prior live pose and rejects airborne transitions and diagnostic profiles',function()
 local f=perspective_fixture();f:beginPerspective(true);eq(life_pose(1,0,1,'depart',1),false);eq(f.writes,0)
 f=fixture();f:begin();f:pose(1,0,1,2,3);eq(MineCome.GameplayMovementPose(A,2,100,1,2,3,nil,nil,'depart',1),false)
 for _,phase in ipairs({'prior','depart','arrive'})do
  for _,glide in ipairs({true,false})do
   f=travel_fixture()
   if phase=='arrive' then eq(life_pose(2,100,1,'depart',1),true);f:fire('tick',.11)end
   local prior=phase=='prior';local from=phase=='arrive'
   local accepted=MineCome.GameplayMovementPose(A,3,200,from and 8 or 1,2,3,0,1,
    not prior and phase or nil,not prior and 1 or nil,from and 1 or nil,from and 2 or nil,from and 3 or nil,glide and .4 or 1.62,glide,not glide)
   eq(accepted,prior)
   if prior then eq(life_pose(4,250,1,'depart',1),false)end
   eq(f:activeTimers(),0);eq(f.writes,0)
  end
 end
end)
test('an arrival still needs an exact origin, fresh pose, current geometry generation and live lease',function()
 -- First departure is at zero. A tiny nonzero coordinate can have a
 -- squared distance of zero on both float and double Lua builds.
 local tiny=1e-200;if tiny==0 then tiny=1e-25 end
 for _,case in ipairs({
  {2,200,2,0,2,3,'sequence_replayed_or_invalid'},
  {3,100,2,0,2,3,'source_time_invalid'},
  {3,200,1,0,2,3,'camera_geometry_generation_invalid'},
  {3,200,2,tiny,2,3,'arrival_identity_changed'},
  {3,200,2,0,2.01,3,'arrival_identity_changed'},
  {3,200,2,0,2,3.01,'arrival_identity_changed'},
  {3,200,2,0,nil,3,'arrival_identity_changed'},
  {3,200,2,0,2,3,'source_lease_expired'},
 })do
  local f=travel_fixture()
  eq(MineCome.GameplayMovementPose(A,2,100,0,2,3,0,2,'depart',1),true);f:fire('tick',.11)
  if case[7]=='source_lease_expired' then f.time=f.time+.4 end
  eq(MineCome.GameplayMovementPose(A,case[1],case[2],8,2,3,0,case[3],'arrive',1,case[4],case[5],case[6]),false)
  f:lastReason(case[7]);eq(lifecycle_count(f),1);eq(f.position.x,0);eq(f:activeTimers(),0)
 end
end)
test('an aborted, failed or inexact arrival cannot emit an applied receipt',function()
 for _,fault in ipairs({'end','dead','changed','stale','write','timeout'})do
  local f=travel_fixture();eq(life_pose(2,100,1,'depart',1),true);f:fire('tick',.11)
  eq(life_pose(3,200,8,'arrive',1,1),true)
  if fault=='end' then f:finishPerspective();eq(f.writes,0)
  elseif fault=='dead' then player.actor.IsDead=function()return true end;f:fire('tick',.01);f:lastReason('unsafe_player_state');eq(f.writes,0)
  elseif fault=='changed' then
   local draws=#f.body_draws;player.id=18;f:fire('tick',.01);f:finishPerspective()
   f:lastReason('body_restore_failed:player_changed');eq(f.writes,0);eq(#f.body_draws,draws)
  elseif fault=='stale' then f:fire('tick',.401);f:lastReason('source_lease_expired');eq(f.writes,0)
  elseif fault=='write' then f.write_error=true;f:fire('tick',.01);f:lastReason('position_write_failed')
  else
   local setter=player.SetWorldPos;player.SetWorldPos=function(self,v)setter(self,v);f.position.x=f.position.x+.00002 end
   for i=4,22 do f:fire('tick',.1);eq(life_pose(i,i*100,8,'arrive',1,1),true)end
   f:fire('tick',.11);f:lastReason('arrival_ack_expired')
  end
  eq(f:activeTimers(),0);eq(lifecycle_count(f),1)
 end
end)
local function check_distant_head(phase,reopened)
 for _,fault in ipairs({'none','expired','unrelated','camera'})do
  local f,seq,from
  if reopened then
   -- Loading a dead save moves the feet once before the Respawn click.
   f=perspective_fixture();eq(f:beginPerspective(true),true);seq,from=1,-5
  else
   f=travel_fixture();seq,from=2,1.1
  end
  eq(life_pose(seq,100,from,phase=='respawn' and 'dead' or 'depart',1),true);f:fire('tick',.11)
  eq(lifecycle_count(f),1);eq(f.writes,1);eq(f.position.x,from)
  f:fire('tick',.01);eq(MineCome._gameplay_movement.active.resume_head,nil)
  local head=player.actor.GetHeadPos;local old=head();player.actor.GetHeadPos=function()return copy(old)end
  eq(life_pose(seq+1,200,8,phase,1,from),true);f:fire('tick',.01)
  eq(lifecycle_count(f),2);eq(f.position.x,8)
  if fault=='unrelated' then old.y=old.y+1
  elseif fault=='camera' then System.GetViewCameraPos=function()return copy(old)end end
  f:fire('tick',fault=='expired' and .26 or .01)
  if fault=='none' then
   eq(MineCome.GameplayMovementCombatView(A).origin.x,8);player.actor.GetHeadPos=head;f:fire('tick',.01)
   eq(MineCome._gameplay_movement.active.resume_head,nil);f:finishPerspective()
  else f:lastReason(fault=='camera' and 'camera_unavailable' or 'head_camera_unavailable')end
  eq(f:activeTimers(),0);eq(f.writes,2);eq(f.camera_writes,0)
 end
end
test('distant command arrival tolerates only a brief previous head with the correct native camera',function()
 check_distant_head('arrive',false)
end)
test('distant respawn uses the same bounded head check after a fresh death or reopening dead',function()
 check_distant_head('respawn',false)
 check_distant_head('respawn',true)
end)
local function dialogue_fixture(mode,eye)
 local f=perspective_fixture()
 player.human.IsInDialog=function()return f.speaking==true end
 local ray=Physics.RayWorldIntersection
 Physics.RayWorldIntersection=function(o,d,n,mask,skip,skip2,hits)
  if d.x~=0 or d.y~=0 or d.z~=-.8 then return ray(o,d,n,mask,skip,skip2,hits) end
  eq(skip,17);eq(skip2,nil)
  if mask==ent_terrain then
   eq(n,1);if f.static_only then return 0 end
  else eq(mask,ent_static);eq(n,16);f.static_rays=(f.static_rays or 0)+1 end
  if f.miss then return 0 end
  local z=f.floor_z or 3
  hits[1]={dist=o.z-z,pos={x=o.x,y=o.y,z=z},normal={x=0,y=0,z=1}}
  if f.corrupt then return f.corrupt(hits) end
  return 1
 end
 function f:heartbeat()
  local seq=MineCome._gameplay_movement.active.sequence+1
  eq(self:pose(seq,(seq-1)*50,1,2,3,mode or 0,1,eye or 1.62,false),true)
  self:fire('tick',.05)
 end
 function f:hold(id)return MineCome.GameplayMovementDialogueHold(A,id or 1)end
 function f:release(id)return MineCome.GameplayMovementDialogueRelease(A,id or 1)end
 eq(f:beginPerspective(true),true)
 for i=1,4 do f:heartbeat() end
 return f
end
test('dialogue prompt only while stationary on a fresh first-person pose',function()
 local f=dialogue_fixture()
 local s=MineCome._gameplay_movement.active
 local ready=MineCome.GameplayMovementDialogueReady
 eq(ready(A),true);eq(ready(B),false);eq(s.last_dialogue_token,nil)
 s.latest.stationary=false;eq(ready(A),false);s.latest.stationary=true
 s.requested_mode=1;eq(ready(A),false);s.requested_mode=0
 s.eye_height=1.27;eq(ready(A),false);s.eye_height=1.62
 s.latest.received=s.latest.received-.2;eq(ready(A),false);f:heartbeat()
 eq(ready(A),true);eq(f:hold(),true);eq(ready(A),false)
end)
test('dialogue ray uses only current complete Minecraft geometry at the crosshair',function()
 local f=dialogue_fixture()
 local s=MineCome._gameplay_movement.active
 local function reach(x)return MineCome.GameplayMovementDialogueReach(A,{x=x,y=2,z=4.62},{x=0,y=1,z=0},4.5)end
 s.camera_geometry={generation=1,complete=true,boxes={{.5,3,3,1.5,4,5}}}
 assert(math.abs(reach(1)-.999)<.0001);eq(reach(1.55),4.5)
 s.camera_geometry.complete=false;eq(reach(1),0)
 s.camera_geometry.complete=true;s.camera_geometry.generation=2;eq(reach(1),0)
 f:finishPerspective()
end)
test('a native conversation keeps the movement lease without sampling the cinematic or writing feet',function()
 local f=dialogue_fixture()
 eq(f.body_visible,false);eq(f:hold(),true);eq(f.body_visible,true)
 local draws,writes,views=#f.body_draws,f.writes,0
 local read=System.GetViewCameraDir
 System.GetViewCameraDir=function()views=views+1;return read()end
 f.camera={position={x=45,y=2,z=8},direction={x=1,y=0,z=0}}
 f.speaking=true;f.position.x=1.06;f.velocity.x=.55
 for i=1,26 do f:heartbeat()end
 local ok,why=MineCome.GameplayMovementSample(A,1,true,4)
 eq(ok,false);eq(why,'dialogue_held');eq(MineCome.GameplayMovementCombatView(A),nil)
 ok,why=f:release();eq(ok,false);eq(why,'dialogue_settling')
 eq(views,0);eq(f.writes,writes);eq(f.camera_writes,0);eq(#f.body_draws,draws)
 f.speaking=false;f.position.x=1;f.velocity.x=0
 eq(f:release(),false);f:fire('tick',.06);eq(f:release(),false) -- no fresh guest pose
 f:heartbeat();eq(f:release(),false) -- cinematic still up
 f.camera=nil;f:heartbeat();eq(f:release(),true)
 eq(f.body_visible,false);eq(f.writes,writes);eq(f.resets,0)
 eq(MineCome.GameplayMovementSample(A,1,true),true);assert(MineCome.GameplayMovementCombatView(A))
 local seq=MineCome._gameplay_movement.active.sequence+1
 eq(f:pose(seq,(seq-1)*50,1.2,2,3,0,1,1.62,false),true)
 f:fire('tick',.11);eq(f.position.x,1.2);f:finishPerspective();eq(f.body_visible,true)
end)
test('only the correct run and monotonic token may hand off and resume the same actor',function()
 local f=dialogue_fixture();local draws=#f.body_draws
 for _,id in ipairs({0,-1,1.5,10000001,math.huge,0/0,'1'})do eq(f:hold(id),false)end
 eq(MineCome.GameplayMovementDialogueHold(B,1),false);eq(f:release(),false);eq(#f.body_draws,draws)
 eq(f:hold(7),true);eq(f:hold(7),true);eq(#f.body_draws,draws+1)
 eq(MineCome.GameplayMovementDialogueRelease(B,7),false);eq(f:hold(8),false);eq(f:release(8),false)
 eq(f:release(7),false);f:heartbeat();f:heartbeat();eq(f:release(7),true)
 eq(f:release(7),false);eq(f:hold(6),false);eq(f:hold(7),false);eq(f:hold(8),true)
 f.speaking=true;f:finishPerspective();eq(f.body_visible,true);eq(f.resets,0);eq(f.writes,0)
 eq(f:release(8),false);f:lastReason('explicit_stop')
end)
test('a leased first-person pitch is reset and verified before talk and reacquired only after release',function()
 local f=dialogue_fixture()
 f.look={x=0,y=.8,z=-.6};f:heartbeat();f:heartbeat()
 assert(f.camera_writes>0);local writes=f.camera_writes
 local ok,why=f:hold();eq(ok,false);eq(why,'dialogue_settling');eq(f.resets,1)
 f:heartbeat();eq(f:hold(),true);eq(f.camera,nil);eq(f.body_visible,true)
 f:heartbeat();eq(f.camera_writes,writes);eq(f.resets,1)
 eq(f:release(),false);f:heartbeat();f:heartbeat();eq(f:release(),true);eq(f.body_visible,false)
 f:heartbeat();assert(f.camera_writes>writes);f:finishPerspective()
end)
test('talk requires a fresh stationary first-person guest and a real supported native character',function()
 for _,prepare in ipairs({
  function(f)f.speaking=true end,
  function()player.human.IsInDialog=nil end,
  function()player.human.IsMounted=function()return true end end,
  function(f)f.velocity.z=.25 end,
  function(f)f.time=f.time+.16 end,
  function(f)eq(f:pose(5,200,1.1,2,3,0,1,1.62,false),true)end,
  function(f)MineCome._gameplay_movement.active.pending_view={seq=3}end,
  function(f)f.floor_z=2.65 end,
  function(f)f.miss=true end,
  function(f)f.corrupt=function(h)h[1].normal.z=.1;return 1 end end,
  function(f)f.corrupt=function(h)h[1].pos.x=2;return 1 end end,
  function(f)f.corrupt=function(h)h[3]=h[1];return 1 end end,
  function(f)f.corrupt=function()error('physics unavailable')end end
 })do
  local f=dialogue_fixture();ent_static=2;prepare(f);eq(f:hold(),false)
  eq(f.static_rays,f.miss and 1 or nil);eq(f.body_visible,false);eq(f.writes,0);f:finishPerspective()
 end
 local f=dialogue_fixture(1);eq(f:hold(),false);f:finishPerspective()
 f=dialogue_fixture(0,1.27);eq(f:hold(),false);f:finishPerspective()
 f=dialogue_fixture();ent_static=2;f.static_only=true;eq(f:hold(),true);eq(f.static_rays,1);f:finishPerspective()
end)
test('native displacement, actor loss and source lease expiry end dialogue in place',function()
 for _,case in ipairs({
  {'unexpected_player_navigation',function(f)f.position.y=2.36 end},
  {'player_changed',function()player.id=29 end},
  {'unsafe_player_state',function()player.actor.IsDead=function()return true end end},
  {'source_lease_expired',function(f)f.time=f.time+.41 end}
 })do
  local f=dialogue_fixture();eq(f:hold(),true);case[2](f);local pos=copy(f.position)
  f:fire('tick',.01);f:lastReason(case[1]);eq(f:activeTimers(),0)
  eq(f.position.y,pos.y);eq(f.writes,0);eq(f.body_visible,true);eq(f.resets,0)
 end
end)
test('changing guest location, standing eye or perspective while talking cannot queue a delayed write',function()
 for _,pose in ipairs({{1.001,0,1.62},{1,0,1.27},{1,1,1.62}})do
  local f=dialogue_fixture();eq(f:hold(),true)
  eq(f:pose(5,200,pose[1],2,3,pose[2],1,pose[3],false),false)
  f:lastReason('dialogue_pose_changed');eq(f.writes,0);eq(f:activeTimers(),0);eq(f.body_visible,true)
 end
end)
test('missing footing or an incompatible post-dialogue position times out without dragging the player',function()
 for _,fault in ipairs({function(f)f.miss=true end,function(f)f.position.x=1.17 end})do
  local f=dialogue_fixture();eq(f:hold(),true);fault(f)
  eq(f:release(),false)
  for i=1,31 do f:heartbeat()end
  eq(f:release(),false);f:lastReason('dialogue_recovery_timeout');eq(f.writes,0);eq(f.body_visible,true)
 end
end)
test('a failed character renderer handoff leaves cleanup with the original movement owner',function()
 local f=dialogue_fixture();f.body_restore_error=true;eq(f:hold(),false)
 f.body_restore_error=false;f:fire('cleanup',.05);f:lastReason('body_restore_failed');eq(f.body_visible,true)
 f=dialogue_fixture();eq(f:hold(),true);eq(f:release(),false);f:heartbeat();f:heartbeat()
 f.body_hide_error=true;eq(f:release(),false);f:lastReason('body_hide_failed');eq(f.body_visible,true)
end)
test('a new conversation line resets the recovery interval and a moving native head can settle',function()
 local f=dialogue_fixture();eq(f:hold(),true);eq(f:release(),false)
 f.speaking=true
 for i=1,33 do f:heartbeat()end
 f.speaking=false;f.position.x=1.02
 eq(f:release(),false);eq(f.body_visible,true)
 f:heartbeat();f:heartbeat()
 f.camera={position={x=1.03,y=2,z=4.68},direction={x=.04,y=math.sqrt(1-.04^2),z=0}}
 eq(f:release(),true);eq(f.writes,0);eq(f.body_visible,false);f:finishPerspective()
end)
test('a cancelled camera handoff and a failed camera reset cannot leave a hidden player',function()
 local f=dialogue_fixture();f.look={x=0,y=.8,z=-.6};f:heartbeat();f:heartbeat()
 eq(f:hold(),false);eq(f:release(),false);f:heartbeat();f:heartbeat()
 eq(f:release(),true);eq(f.resets,1);f:finishPerspective();eq(f.body_visible,true)
 f=dialogue_fixture();f.look={x=0,y=.8,z=-.6};f:heartbeat();f:heartbeat();f.reset_errors=1
 eq(f:hold(),false);f:fire('cleanup',.05);f:lastReason('camera_release_failed')
 eq(f.body_visible,true);eq(f.camera,nil);eq(f:activeTimers(),0)
end)
test('native mutation inside a grounding ray cannot authorize the renderer handoff',function()
 local f=dialogue_fixture();f.corrupt=function()f.position.x=1.2;return 1 end
 eq(f:hold(),false);eq(f.body_visible,false);f:finishPerspective()
 f=dialogue_fixture();eq(f:hold(),true);eq(f:release(),false);f:heartbeat();f:heartbeat()
 f.corrupt=function()player.id=31;return 1 end
 eq(f:release(),false);eq(f.body_visible,true);f:fire('tick',.01);f:lastReason('player_changed')
end)
print('PASS '..passed..' gameplay movement tests (simulated bindings)')
