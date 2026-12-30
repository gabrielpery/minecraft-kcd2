#pragma once

#include "host_depth.hpp"

// Projection convention is checked against the reflected KCD depth equation,
// not guessed from byte offsets. Installed Shaders.pak/PostAA.cfx:1199-1200
// uses CV_ProjMatr[0][2] and [1][2] for projection jitter (column-vector form).
namespace minecome::world_reprojection {
namespace depth = minecome::host_depth;
struct transform {
    std::array<depth::vec4,4> clip{};
    depth::vec3 source_position{}, source_forward{}, source_up{};
    depth::vec3 target_position{}, target_right{}, target_forward{}, target_up{};
    std::array<float,2> source_tan_half{};
    // Signed normalized-texture offset from a resolved colour ray to
    // the same ray in the pre-resolve depth buffer.
    std::array<float,2> depth_uv{};
    bool paired_lens=false;
    bool rotation_only=false;
};

// McWarpPixel's corrected corner depth stays between its two samples
// and hence at or beyond the source near plane. For a
// translated eye the entire strip can be omitted only if EVERY occupied
// camera cone misses the target at every depth. Test the full padded
// rectangles, including the outermost texel corners. Re-evaluate against
// each new presentation even when the exact same atlas stays resident.
inline bool strip_outside(const transform &t,std::uint32_t panels,
        const std::array<depth::vec4,5> &crops,float near_plane) {
    if(t.rotation_only || panels<=32768 || !(near_plane>0))return false;
    const auto &f=t.source_forward,&u=t.source_up;
    const depth::vec3 r{f[1]*u[2]-f[2]*u[1],f[2]*u[0]-f[0]*u[2],f[0]*u[1]-f[1]*u[0]};
    const float a=t.source_tan_half[0],b=t.source_tan_half[1];
    if(!(a>0 && b>0))return false;
    depth::vec3 shift{};
    for(unsigned j=0;j<3;++j)shift[j]=t.source_position[j]-t.target_position[j];
    unsigned remaining=panels&32767u;
    // Inward homogeneous planes W +/- X, W +/- Y. For each plane, evaluate
    // the affine ray at the rectangle corner furthest INSIDE that plane.
    // A negative slope and a negative near endpoint prove separation.
    for(unsigned side=0;side<4 && remaining;++side){
        depth::vec4 plane{};
        for(unsigned j=0;j<4;++j)plane[j]=t.clip[3][j]+(side%2?1.f:-1.f)*t.clip[side/2][j];
        depth::vec3 n{};
        for(unsigned j=0;j<3;++j)n[j]=plane[0]*t.target_right[j]+plane[1]*t.target_up[j]+plane[2]*t.target_forward[j];
        const float x=depth::dot(n,r),y=depth::dot(n,u),z=depth::dot(n,f);
        const float offset=depth::dot(n,shift)+plane[3];
        const float margin=.0001f*(1+std::abs(x)+std::abs(y)+std::abs(z));
        for(unsigned i=0;i<crops.size();++i){
            const unsigned face=(remaining>>(3*i))&7;
            if(!face)continue;
            // Coefficients of the constant, horizontal and vertical terms
            // in McWarpPixel, in each panel's own source depth units.
            float centre,horizontal,vertical;
            switch(face){
            case 1:centre= x;horizontal=-z/a;vertical=y*b/a;break;
            case 2:centre=-x;horizontal= z/a;vertical=y*b/a;break;
            case 3:centre=-z;horizontal=-x*a;vertical=y*b;break;
            case 4:centre= y;horizontal=x*a/b;vertical=-z/b;break;
            case 5:centre=-y;horizontal=x*a/b;vertical= z/b;break;
            default:return false;
            }
            const auto &c=crops[i];
            const float dx=2*(c[0]+(horizontal>0?c[2]:0))-1;
            const float dy=2*(c[1]+(vertical>0?c[3]:0))-1;
            const float slope=centre+dx*horizontal+dy*vertical;
            const float error=margin*(1+std::abs(horizontal)+std::abs(vertical));
            if(slope < -error && offset+near_plane*slope < -(margin+near_plane*error))
                remaining&=~(7u<<(3*i));
        }
    }
    return remaining==0;
}

inline std::optional<transform> make(const depth::sample &s,const depth::expected_view &guest,
        std::uint32_t width,std::uint32_t height,std::uint64_t image_utc,std::uint64_t now,bool surround=false) {
    // This raster profile has one quad per source pixel. Unsupported images
    // keep their overlay only, never a rescaled or unregistered world layer.
    // The source basis describes the already-captured colour/depth image. Its
    // lease must have been valid AT CAPTURE; current-view alignment comes from
    // this presentation's independent native proof. Keep each original UTC.
    // This render-only rule never renews input, movement or strict-fallback age.
    if(width!=1280 || height!=720 || image_utc==0 || !depth::fresh(guest,image_utc) ||
       image_utc>now || now-image_utc>250 || s.captured_unix_ms==0 ||
       s.captured_unix_ms>now || now-s.captured_unix_ms>250)return {};
    transform result;
    result.source_position=guest.position;
    for(unsigned i=0;i<3;++i){
        result.target_position[i]=s.position[i];result.target_right[i]=s.right[i];
        result.target_forward[i]=-s.front[i];result.target_up[i]=s.up[i];
    }
    if(!depth::unit(guest.forward) || !depth::unit(guest.up) ||
       std::abs(depth::dot(guest.forward,guest.up))>.02f ||
       !depth::unit(result.target_right) || !depth::unit(result.target_forward) || !depth::unit(result.target_up))return {};
    const auto cross=[](const depth::vec3 &a,const depth::vec3 &b){return depth::vec3{
        a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};};
    const auto normalize=[](depth::vec3 v){const float length=std::sqrt(depth::dot(v,v));for(auto &x:v)x/=length;return v;};
    // Match JOML setLookAt in GameplayWorldRenderer: the guest renderer
    // orthonormalizes the admitted basis before projecting any world pixels.
    result.source_forward=normalize(guest.forward);
    const auto source_right=normalize(cross(result.source_forward,guest.up));
    result.source_up=cross(source_right,result.source_forward);
    if(depth::dot(cross(result.target_forward,result.target_up),result.target_right)<.999f)return {};
    // A single view has no proof for the rear hemisphere. Surround frames
    // contain the other five frusta from this very same eye and capture.
    // Retain the translation bound for both and clip each quad at the eye.
    float distance=0;
    for(unsigned i=0;i<3;++i){const float d=s.position[i]-guest.position[i];if(!std::isfinite(d))return {};distance+=d*d;}
    if(distance>4.f*4.f || (!surround && (depth::dot(result.source_forward,result.target_forward)<0 ||
       depth::dot(result.source_up,result.target_up)<0)))return {};
    // The reflected float camera can differ by one ULP at the test map's
    // kilometre-scale origin. At most 0.25 mm, never approximate a step.
    result.rotation_only=distance<=.00025f*.00025f;
    if(!std::isfinite(guest.vertical_fov) || guest.vertical_fov<=.05f || guest.vertical_fov>=3.f)return {};
    const float tangent=std::tan(guest.vertical_fov*.5f);
    result.source_tan_half={tangent*static_cast<float>(width)/height,tangent};
    std::array<depth::vec4,4> p{};
    for(unsigned row=0;row<4;++row)for(unsigned col=0;col<4;++col){
        const float value=s.projection_element(row,col);if(!std::isfinite(value))return {};p[row][col]=value;
    }
    // Accept a reflected perspective lens including XY jitter, while refusing
    // oblique, orthographic and unverified packing/convention combinations.
    constexpr float epsilon=.00001f;
    for(const auto index:std::array<std::array<unsigned,2>,8>{{{0,1},{0,3},{1,0},{1,3},{2,0},{2,1},{3,0},{3,1}}})
        if(std::abs(p[index[0]][index[1]])>epsilon)return {};
    if(p[0][0]<=0 || p[1][1]<=0 || std::abs(p[3][3])>epsilon || std::abs(std::abs(p[3][2])-1.f)>epsilon ||
       std::abs(p[0][2])>.02f || std::abs(p[1][2])>.02f)return {};
    const float z_sign=p[3][2]<0?-1.f:1.f;
    for(unsigned row=0;row<4;++row){result.clip[row]=p[row];result.clip[row][2]*=z_sign;}
    // KCD renders depth with per-frame projection jitter, then resolves
    // scene colour before the add-on draws. Keep any *real* off-axis centre.
    if(s.resolved_centre && s.viewport.width>0 && s.viewport.height>0){
        std::array<float,2> uv{};
        bool valid=true;
        for(unsigned i=0;i<2;++i){
            const float centre=(*s.resolved_centre)[i]*z_sign;
            const float size=i==0?s.viewport.width:s.viewport.height;
            uv[i]=(result.clip[i][2]-centre)*(i==0?.5f:-.5f)/result.clip[3][2];
            // A mismatch larger than one native render texel is not
            // sub-pixel sampling. Keep the original paired projection.
            if(!std::isfinite(centre) || std::abs(centre)>.02f ||
               !std::isfinite(size) || std::abs(uv[i])*size>1.001f)valid=false;
        }
        if(valid){
            result.paired_lens=true;
            result.depth_uv=uv;
            for(unsigned i=0;i<2;++i)result.clip[i][2]=(*s.resolved_centre)[i]*z_sign;
        }
    }
    if(!std::isfinite(s.far_metres) || s.far_metres<=1)return {};
    for(const float d:std::array<float,3>{1.f,10.f,s.far_metres*.5f}){
        const float actual=(result.clip[2][2]*d+result.clip[2][3])/(result.clip[3][2]*d+result.clip[3][3]);
        const float expected=s.ratio[0]+s.ratio[1]*s.far_metres/d;
        if(!std::isfinite(actual) || !std::isfinite(expected) || std::abs(actual-expected)>.00002f)return {};
    }
    return result;
}
} // namespace minecome::world_reprojection
