// Genuine Minecraft pixels with an original cursor for the captured inventory.
// Minecraft's OS cursor is not part of its framebuffer. No inventory is redrawn.
#ifndef MINECOME_WORLD_SOURCE_WIDTH
#define MINECOME_WORLD_SOURCE_WIDTH 1280
#endif
#ifndef MINECOME_WORLD_SOURCE_HEIGHT
#define MINECOME_WORLD_SOURCE_HEIGHT 720
#endif
texture McHud1 : MINECOME_HUD_1;
texture McHud2 : MINECOME_HUD_2;
texture McHud3 : MINECOME_HUD_3;
texture McHostDepth : DEPTH;
sampler McHostDepthSampler { Texture=McHostDepth; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };
sampler McHudSampler1 { Texture=McHud1; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };
sampler McHudSampler2 { Texture=McHud2; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };
sampler McHudSampler3 { Texture=McHud3; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };
uniform bool McHudActive = false;
uniform int McHudFrame = 0;
uniform float4 McHudRect = float4(0,0,1,1);
uniform bool McHudCursorVisible = false;
uniform float4 McHudCursor = float4(0,0,1,0);
// Format2 is a vertical atlas: overlay, world color, then float depth bytes.
// Only the world layer participates in scene occlusion; hands/UI stay in front.
uniform bool McHudLayers = false;
uniform bool McHostDepthAvailable < source="bufready_depth"; >;
uniform bool McHostDepthReady = false;
uniform float4 McHostProjection = float4(0,0,0,0);
uniform float4 McHostNearest = float4(0,0,0,0);
uniform float2 McGuestProjection = float2(0.05,512);
// Native validates source identity/age, exact1280x720 atlas dimensions, current
// camera/depth ownership and these finite bases/projection rows before enabling.
// Source UTC is never renewed by this current-view rasterization.
uniform bool McWorldWarpReady = false;
uniform bool McWarpSurround = false;
uniform bool McWarpRotation = false;
// First source index, rectangle width and covered pixel count. These use
// original atlas coordinates and do not rescale even a single texel.
uniform int3 McWarpTop = int3(0,1,0);
uniform int3 McWarpBottom = int3(0,1,0);
// MCP1 uses five 3-bit face indices, with bit 15 set even when there
// are no off-axis blocks and all 720 rows belong to the forward view.
uniform int McPanelFaces = 0;
uniform float4 McPanel0 = 0;
uniform float4 McPanel1 = 0;
uniform float4 McPanel2 = 0;
uniform float4 McPanel3 = 0;
uniform float4 McPanel4 = 0;
uniform float3 McWarpSourceOrigin = 0;
uniform float3 McWarpSourceForward = float3(0,1,0);
uniform float3 McWarpSourceUp = float3(0,0,1);
uniform float2 McWarpSourceTanHalf = float2(1,1);
uniform float3 McWarpTargetOrigin = 0;
uniform float3 McWarpTargetRight = float3(1,0,0);
uniform float3 McWarpTargetForward = float3(0,1,0);
uniform float3 McWarpTargetUp = float3(0,0,1);
// Canonical rows act on (right,up,positive-forward,1), including native jitter.
uniform float4 McWarpClipX = float4(1,0,0,0);
uniform float4 McWarpClipY = float4(0,1,0,0);
uniform float4 McWarpClipZ = float4(0,0,1,0);
uniform float4 McWarpClipW = float4(0,0,1,0);
texture McWarpNearest { Width=BUFFER_WIDTH; Height=BUFFER_HEIGHT; Format=R32F; MipLevels=1; };
texture McWarpWorld { Width=BUFFER_WIDTH; Height=BUFFER_HEIGHT; Format=RGBA8; MipLevels=1; };
sampler McWarpNearestSampler { Texture=McWarpNearest; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };
sampler McWarpWorldSampler { Texture=McWarpWorld; AddressU=CLAMP; AddressV=CLAMP; MinFilter=POINT; MagFilter=POINT; MipFilter=POINT; };

float4 McPanelRect(uint column) {
    return column==0 ? McPanel0 : column==1 ? McPanel1 :
           column==2 ? McPanel2 : column==3 ? McPanel3 : McPanel4;
}
uint McPanelFace(uint column) {
    return McPanelFaces==0 ? column+1 : (uint(McPanelFaces)>>(3*column))&7;
}
bool McUsesStrip() { return McWarpSurround && McPanelFaces!=32768; }

// One independent quad per source pixel, with bounded corner corrections.
// Adjacent pixels never share a triangle. Uncovered pixels remain transparent.
struct McWarpVertex {
    float4 position : SV_Position;
    float2 source : TEXCOORD0;
    float targetDepth : TEXCOORD1;
};
McWarpVertex McWarpPixel(uint id) {
    McWarpVertex output;
    output.position=float4(2,2,2,1); output.source=0; output.targetDepth=0;
    if (!McWorldWarpReady || !McHudActive || !McHudLayers || id >= MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6) return output;
    uint pixel=id/6, vertex=id%6;
    float2 cell=float2(pixel%MINECOME_WORLD_SOURCE_WIDTH,pixel/MINECOME_WORLD_SOURCE_WIDTH);
    float2 source=(cell+0.5)/float2(MINECOME_WORLD_SOURCE_WIDTH,MINECOME_WORLD_SOURCE_HEIGHT);
    float4 colour=tex2Dlod(McHudSampler1,float4(source.x,(source.y+1.0)/3.0,0,0));
    if (!(colour.a>0)) return output;
    uint4 bytes=(uint4)round(tex2Dlod(McHudSampler1,float4(source.x,(source.y+2.0)/3.0,0,0))*255.0);
    float raw=asfloat(bytes.x | (bytes.y<<8) | (bytes.z<<16) | (bytes.w<<24));
    if (!(raw>=0 && raw<1)) return output;
    float depth=McGuestProjection.x*McGuestProjection.y /
        (McGuestProjection.y-raw*(McGuestProjection.y-McGuestProjection.x));
    if (!(depth>0) || isinf(depth) || isnan(depth)) return output;
    float3 sourceRight=cross(McWarpSourceForward,McWarpSourceUp);
    float3 sourceForward=McWarpSourceForward, sourceUp=McWarpSourceUp;
    float2 faceSize=float2(MINECOME_WORLD_SOURCE_WIDTH,MINECOME_WORLD_SOURCE_HEIGHT);
    float2 tileCell=cell, tanHalf=McWarpSourceTanHalf;
    float4 region=float4(0,0,1,1);
    if (McUsesStrip()) {
        // Inverse of GameplayBlockViews. The primary and five side frusta
        // partition rays through a box (+/-a,+/-b,+/-1) at the same eye.
        // The colour lookup retains the original full-atlas pixel centre.
        if (cell.y < 560) faceSize.y=560;
        else {
            faceSize=float2(256,160);
            uint slot=uint(cell.x)/256;
            tileCell-=float2(256*slot,560);
            uint face=McPanelFace(slot);
            if (face==0) return output;
            uint column=face-1;
            if (McPanelFaces!=0) region=McPanelRect(slot);
            if (column < 2) {
                float side=column < 1 ? 1.0 : -1.0;
                sourceForward=sourceRight*side;
                sourceRight=-McWarpSourceForward*side;
                tanHalf=float2(1.0,tanHalf.y)/tanHalf.x;
            } else if (column < 3) {
                sourceForward=-sourceForward;
                sourceRight=-sourceRight;
            } else {
                float side=column < 4 ? 1.0 : -1.0;
                sourceForward=McWarpSourceUp*side;
                sourceUp=-McWarpSourceForward*side;
                tanHalf=float2(tanHalf.x,1.0)/tanHalf.y;
            }
        }
    }
    float2 faceUV=(tileCell+0.5)/faceSize;
    faceUV.y=1-faceUV.y;
    float2 centrePlane=((region.xy+faceUV*region.zw)*2-1)*tanHalf;
    float3 relative=McWarpSourceOrigin-McWarpTargetOrigin+
        depth*(sourceForward+sourceRight*centrePlane.x+sourceUp*centrePlane.y);
    // Reject the whole pixel if its plane crosses the target eye. Replacing
    // only individual behind-eye vertices would create artificial triangles.
    float2 halfExtent=depth*tanHalf*region.zw/faceSize;
    float minimumDepth=dot(relative,McWarpTargetForward)-
        abs(dot(sourceRight,McWarpTargetForward))*halfExtent.x-
        abs(dot(sourceUp,McWarpTargetForward))*halfExtent.y;
    if (!(minimumDepth>0.0001)) return output;
    float2 corner=vertex==0?float2(0,0):vertex==1?float2(1,0):
        vertex==2?float2(0,1):vertex==3?float2(0,1):vertex==4?float2(1,0):float2(1,1);
    relative+=sourceRight*((corner.x-0.5)*2.0*halfExtent.x)+
        sourceUp*((0.5-corner.y)*2.0*halfExtent.y);
    // Inverse depth is affine on a planar face. The corner shared with
    // a diagonal neighbour is halfway between their sample centres.
    // Correct its parallax without filtering colour or expanding silhouettes.
    // Reject discontinuities, panel crossings and fragments close to the
    // target eye. The near check covers every possible corner of the quad.
    float2 offset=corner*2.0-1.0;
    float2 adjacent=tileCell+offset;
    float3 translation=McWarpSourceOrigin-McWarpTargetOrigin;
    if (all(adjacent>=0) && all(adjacent<faceSize) &&
        minimumDepth>0.00011+0.042*abs(dot(translation,McWarpTargetForward))) {
        float2 neighborUV=source+offset/float2(MINECOME_WORLD_SOURCE_WIDTH,MINECOME_WORLD_SOURCE_HEIGHT);
        uint4 db=(uint4)round(tex2Dlod(McHudSampler1,float4(neighborUV.x,(neighborUV.y+2.0)/3.0,0,0))*255.0);
        float other=asfloat(db.x | (db.y<<8) | (db.z<<16) | (db.w<<24));
        float ratio=(raw-other)*0.5*depth*(1.0/McGuestProjection.x-1.0/McGuestProjection.y);
        // Retain the 1% and 3 cm limits for an unconfirmed slope.
        bool close=abs(ratio)<=0.01 && abs(ratio)*depth<=0.0297;
        // Near a grazing angle a single texel can span more than 3 cm.
        // Permit the steeper slope only if a third sample in the SAME
        // panel confirms a constant inverse-depth gradient through it.
        float2 opposite=tileCell-offset;
        if (!close && abs(ratio)<=0.04 && abs(ratio)*depth<=0.0864 &&
            all(opposite>=0) && all(opposite<faceSize)) {
            float2 oppositeUV=source-offset/float2(MINECOME_WORLD_SOURCE_WIDTH,MINECOME_WORLD_SOURCE_HEIGHT);
            uint4 backBytes=(uint4)round(tex2Dlod(McHudSampler1,float4(oppositeUV.x,(oppositeUV.y+2.0)/3.0,0,0))*255.0);
            float back=asfloat(backBytes.x | (backBytes.y<<8) | (backBytes.z<<16) | (backBytes.w<<24));
            close=back>=0 && back<1 && abs((back-raw)-(raw-other))<0.000004;
        }
        if (close && other>=0 && other<1)
            relative=(relative+ratio*translation)/(1.0+ratio);
    }
    float4 local=float4(dot(relative,McWarpTargetRight),dot(relative,McWarpTargetUp),dot(relative,McWarpTargetForward),1);
    float4 clip=float4(dot(McWarpClipX,local),dot(McWarpClipY,local),dot(McWarpClipZ,local),dot(McWarpClipW,local));
    if (any(isnan(clip)) || any(isinf(clip))) return output;
    output.position=clip; output.source=source; output.targetDepth=local.z;
    return output;
}
McWarpVertex McWarpVS(uint id : SV_VertexID) {
    return McWarpPixel(id);
}
McWarpVertex McCompactVS(uint id : SV_VertexID) {
    uint index=id/6;
    bool top=index<uint(McWarpTop.z);
    uint3 rect=uint3(top ? McWarpTop : McWarpBottom);
    if(!top)index-=uint(McWarpTop.z);
    if(index>=rect.z)return McWarpPixel(MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6);
    uint pixel=rect.x+(index/rect.y)*MINECOME_WORLD_SOURCE_WIDTH+(index%rect.y);
    return McWarpPixel(pixel*6+id%6);
}
// Two disjoint whole-row spans in original raster order. The CPU only
// selects a shorter draw when both spans fit completely in that draw.
McWarpVertex McRowsVS(uint id : SV_VertexID) {
    uint first=uint(McWarpTop.z)*6;
    if(id<first)return McWarpPixel(uint(McWarpTop.x)*6+id);
    id-=first;
    if(id>=uint(McWarpBottom.z)*6)return McWarpPixel(MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6);
    return McWarpPixel(uint(McWarpBottom.x)*6+id);
}
float McWarpNearestPS(McWarpVertex input) : SV_Target {
    if (!(input.targetDepth>0)) discard;
    return 1.0/input.targetDepth;
}
float4 McWarpWorldPS(McWarpVertex input) : SV_Target {
    if (!(input.targetDepth>0)) discard;
    float inverseDepth=1.0/input.targetDepth;
    float nearest=tex2D(McWarpNearestSampler,input.position.xy/float2(BUFFER_WIDTH,BUFFER_HEIGHT)).r;
    // Both passes execute identical geometry/interpolation. R32F roundoff is
    // allowed only at float precision, not a physical-depth surface dilation.
    if (!(nearest>0) || inverseDepth<nearest-max(nearest*0.0000005,0.00000001)) discard;
    return tex2D(McHudSampler1,float2(input.source.x,(input.source.y+1.0)/3.0));
}
void McHudVS(uint id : SV_VertexID, out float4 position : SV_Position, out float2 uv : TEXCOORD) {
    uv = float2((id << 1) & 2, id & 2);
    position = float4(uv * float2(2,-2) + float2(-1,1),0,1);
}
bool McHudArrow(float2 p) {
    // Pixel-aligned arrow: triangle and short diagonal stem.
    bool head = p.x >= 0 && p.y >= 0 && p.y <= 12 && p.x <= p.y * 0.75 && p.x <= 9;
    bool stem = p.y >= 9 && p.y <= 17 && p.x >= 3 && p.x <= 7 && abs(p.x - (p.y * 0.4 - 0.6)) <= 1.5;
    return head || stem;
}
// With a shared eye, each output ray has exactly one source texel.
// Invert the current jittered projection directly, avoiding both geometry
// passes and all intermediate targets. Translation retains the quad path.
float4 McRotation(float2 uv, out float metres) {
    metres=0;
    float2 screen=uv*float2(2,-2)+float2(-1,1);
    float2 local=(screen*McWarpClipW.z-float2(McWarpClipX.z,McWarpClipY.z))/float2(McWarpClipX.x,McWarpClipY.y);
    float3 ray=McWarpTargetForward+local.x*McWarpTargetRight+local.y*McWarpTargetUp;
    float3 q=float3(dot(ray,cross(McWarpSourceForward,McWarpSourceUp)),dot(ray,McWarpSourceUp),dot(ray,McWarpSourceForward));
    q.xy/=McWarpSourceTanHalf;
    float3 a=abs(q);
    float axial;
    float2 pixel;
    if(q.z>0 && q.z>=max(a.x,a.y)) {
        axial=q.z;
        float2 size=float2(MINECOME_WORLD_SOURCE_WIDTH,McUsesStrip()?560:MINECOME_WORLD_SOURCE_HEIGHT);
        pixel=min(size-1,floor((q.xy/q.z*float2(.5,-.5)+.5)*size));
    } else {
        if(!McUsesStrip()) return 0;
        uint face;
        float2 p;
        if(a.z>=max(a.x,a.y)){
            face=3; axial=a.z; p=float2(-q.x,q.y)/a.z;
        } else if(a.x>=a.y){
            face=q.x>0?1:2; axial=a.x*McWarpSourceTanHalf.x;
            p=float2(q.x>0?-q.z:q.z,q.y)/a.x;
        } else {
            face=q.y>0?4:5; axial=a.y*McWarpSourceTanHalf.y;
            p=float2(q.x,q.y>0?-q.z:q.z)/a.y;
        }
        p=p*.5+.5;
        uint slot=face-1;
        if(McPanelFaces!=0){
            slot=5;
            [unroll] for(uint i=0;i<5;i++){
                float4 rect=McPanelRect(i);
                if(slot==5 && McPanelFace(i)==face && all(p>=rect.xy) && all(p<=rect.xy+rect.zw))slot=i;
            }
            if(slot==5) return 0;
            float4 crop=McPanelRect(slot);
            p=(p-crop.xy)/crop.zw;
        }
        p.y=1-p.y;
        pixel=float2(slot*256,560)+clamp(floor(p*float2(256,160)),0,float2(255,159));
    }
    float2 st=(pixel+.5)/float2(MINECOME_WORLD_SOURCE_WIDTH,MINECOME_WORLD_SOURCE_HEIGHT);
    float4 world=tex2Dlod(McHudSampler1,float4(st.x,(st.y+1)/3,0,0));
    if(!(world.a>0)) return 0;
    uint4 bytes=(uint4)round(tex2Dlod(McHudSampler1,float4(st.x,(st.y+2)/3,0,0))*255.0);
    float raw=asfloat(bytes.x|(bytes.y<<8)|(bytes.z<<16)|(bytes.w<<24));
    if(!(raw>=0 && raw<1 && axial>0))return 0;
    metres=McGuestProjection.x*McGuestProjection.y/
        ((McGuestProjection.y-raw*(McGuestProjection.y-McGuestProjection.x))*axial);
    float clipZ=McWarpClipZ.z*metres+McWarpClipZ.w;
    if(!(clipZ>=0 && clipZ<=McWarpClipW.z*metres))return 0;
    return world;
}
float4 McHudPS(float4 position : SV_Position, float2 uv : TEXCOORD) : SV_Target {
    if (!McHudActive || any(McHudRect.zw <= 0)) return 0;
    float2 source = (uv - McHudRect.xy) / McHudRect.zw;
    if (any(source < 0) || any(source >= 1)) return 0;
    float4 color;
    if (McHudLayers) {
        float4 overlay = tex2D(McHudSampler1,float2(source.x,source.y/3.0));
        // A guest screen UV is not a current world ray. A missing proof or
        // camera cut must never pin an old block to the player's crosshair.
        float4 world = 0;
        float guestMetres=0;
        if (McWorldWarpReady && McHostDepthReady && McHostDepthAvailable) {
            if(McWarpRotation)world=McRotation(uv,guestMetres);
            else world=tex2D(McWarpWorldSampler,uv);
        }
        if (world.a > 0) {
            float raw = tex2D(McHostDepthSampler,uv).r;
            // KCD2 tools LinearizeDepthPS, including its separate nearest-camera
            // projection. Coefficients come from reflected CBPerViewGlobal:b6.
            float sky = McHostProjection.w > 0.5 ? 0.0 : 1.0;
            if (raw != sky) {
                float normalized = McHostProjection.y/(raw-McHostProjection.x);
                float nearestMax = McHostProjection.y/(McHostNearest.z-McHostProjection.x);
                if (normalized < nearestMax) normalized = McHostNearest.y/(raw-McHostNearest.x);
                float metres = normalized*McHostProjection.z;
                if(!McWarpRotation)guestMetres=1.0/max(tex2D(McWarpNearestSampler,uv).r,0.00000001);
                if (metres > 0 && metres < McHostProjection.z && guestMetres > metres + 0.03)
                    world = 0;
            }
        }
        color = overlay + world*(1.0-overlay.a);
    }
    else if (McHudFrame == 0) color = tex2D(McHudSampler1, source);
    else if (McHudFrame == 1) color = tex2D(McHudSampler2, source);
    else color = tex2D(McHudSampler3, source);
    if (McHudCursorVisible) {
        float2 p = floor((position.xy - McHudCursor.xy) / max(1.0,McHudCursor.z));
        if (McHudArrow(p)) {
            bool inside = McHudArrow(p+float2(1,0)) && McHudArrow(p-float2(1,0)) &&
                          McHudArrow(p+float2(0,1)) && McHudArrow(p-float2(0,1));
            color = inside ? float4(1,1,1,1) : float4(0,0,0,1);
        }
    }
    return color;
}
// ReShade6.8.0 FX forcibly disables hardware depth writes/tests. Positive
// reciprocal depth with MAX blending supplies nearest-surface arbitration in
// an independently zero-cleared R32F target; the colour pass resolves against it.
// Native must keep this technique ordered before MineComeHud.
technique MineComeWorldWarp {
    pass Nearest {
        VertexShader=McWarpVS; PixelShader=McWarpNearestPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpNearest;
        BlendEnable=true; SrcBlend=ONE; DestBlend=ONE; BlendOp=MAX;
        SrcBlendAlpha=ONE; DestBlendAlpha=ONE; BlendOpAlpha=MAX;
        SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
    pass Resolve {
        VertexShader=McWarpVS; PixelShader=McWarpWorldPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpWorld;
        BlendEnable=false; SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
}
// Only one geometry pair runs at a time. All pairs clear their
// targets independently so a smaller next frame cannot inherit old blocks.
technique MineComeCompactWarp {
    pass CompactNearest {
        VertexShader=McCompactVS; PixelShader=McWarpNearestPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6/4; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpNearest;
        BlendEnable=true; SrcBlend=ONE; DestBlend=ONE; BlendOp=MAX;
        SrcBlendAlpha=ONE; DestBlendAlpha=ONE; BlendOpAlpha=MAX;
        SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
    pass CompactResolve {
        VertexShader=McCompactVS; PixelShader=McWarpWorldPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6/4; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpWorld;
        BlendEnable=false; SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
}
technique MineComeHalfRows {
    pass HalfNearest {
        VertexShader=McRowsVS; PixelShader=McWarpNearestPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6/2; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpNearest;
        BlendEnable=true; SrcBlend=ONE; DestBlend=ONE; BlendOp=MAX;
        SrcBlendAlpha=ONE; DestBlendAlpha=ONE; BlendOpAlpha=MAX;
        SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
    pass HalfResolve {
        VertexShader=McRowsVS; PixelShader=McWarpWorldPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6/2; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpWorld;
        BlendEnable=false; SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
}
technique MineComeWideRows {
    pass WideNearest {
        VertexShader=McRowsVS; PixelShader=McWarpNearestPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6*7/10; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpNearest;
        BlendEnable=true; SrcBlend=ONE; DestBlend=ONE; BlendOp=MAX;
        SrcBlendAlpha=ONE; DestBlendAlpha=ONE; BlendOpAlpha=MAX;
        SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
    pass WideResolve {
        VertexShader=McRowsVS; PixelShader=McWarpWorldPS;
        VertexCount=MINECOME_WORLD_SOURCE_WIDTH*MINECOME_WORLD_SOURCE_HEIGHT*6*7/10; PrimitiveTopology=TRIANGLELIST;
        RenderTarget=McWarpWorld;
        BlendEnable=false; SRGBWriteEnable=false; ClearRenderTargets=true;
        StencilEnable=false; StencilWriteMask=0; GenerateMipmaps=false;
    }
}
technique MineComeHud {
    pass {
        VertexShader=McHudVS; PixelShader=McHudPS;
        BlendEnable=true;
        SrcBlend=ONE; DestBlend=INVSRCALPHA;
        SrcBlendAlpha=ONE; DestBlendAlpha=INVSRCALPHA;
        SRGBWriteEnable=false;
        ClearRenderTargets=false; StencilEnable=false; StencilWriteMask=0;
        GenerateMipmaps=false;
    }
}
