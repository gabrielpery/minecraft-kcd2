// Executes the actual pinned ReShade FX compiler output on headless D3D11 WARP.
// No game, swapchain, window, input injection, or duplicate reprojection kernel.
#include "effect_codegen.hpp"
#include "effect_parser.hpp"
#include "effect_preprocessor.hpp"
#include "world_reprojection.hpp"
#include "world_bounds.hpp"
#include "stream_bottom_up.hpp"
#include <d3d11.h>
#include <dxgi.h>
#include <wrl/client.h>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>
#include <chrono>
#include <cstring>

using Microsoft::WRL::ComPtr;
namespace fx=reshadefx;
namespace {
unsigned checks=0;
void check(bool ok,const std::string &why){++checks;if(!ok)throw std::runtime_error(why);}
void hr(HRESULT value,const char *what){if(FAILED(value))throw std::runtime_error(std::string(what)+" HRESULT="+std::to_string(static_cast<unsigned long>(value)));}
struct pixel {float r,g,b,a;};
constexpr pixel background{.05f,.1f,.15f,1.f};
bool same(pixel a,pixel b,float e=.002f){return std::abs(a.r-b.r)<e&&std::abs(a.g-b.g)<e&&std::abs(a.b-b.b)<e&&std::abs(a.a-b.a)<e;}
constexpr pixel red{1,0,0,1},blue{0,0,1,1},green{0,1,0,1};
constexpr std::uint32_t red8=0xff0000ff,blue8=0xffff0000,green8=0xff00ff00;
struct texture {ComPtr<ID3D11Texture2D> object;ComPtr<ID3D11ShaderResourceView> srv;ComPtr<ID3D11RenderTargetView> rtv;};
D3D11_BLEND blend(fx::blend_factor v){
 switch(v){case fx::blend_factor::zero:return D3D11_BLEND_ZERO;case fx::blend_factor::one:return D3D11_BLEND_ONE;
 case fx::blend_factor::source_color:return D3D11_BLEND_SRC_COLOR;case fx::blend_factor::one_minus_source_color:return D3D11_BLEND_INV_SRC_COLOR;
 case fx::blend_factor::dest_color:return D3D11_BLEND_DEST_COLOR;case fx::blend_factor::one_minus_dest_color:return D3D11_BLEND_INV_DEST_COLOR;
 case fx::blend_factor::source_alpha:return D3D11_BLEND_SRC_ALPHA;case fx::blend_factor::one_minus_source_alpha:return D3D11_BLEND_INV_SRC_ALPHA;
 case fx::blend_factor::dest_alpha:return D3D11_BLEND_DEST_ALPHA;case fx::blend_factor::one_minus_dest_alpha:return D3D11_BLEND_INV_DEST_ALPHA;}
 throw std::runtime_error("unsupported actual FX blend factor");
}
struct effect {
 unsigned width,height,output_width,output_height;float tanx;
 std::unique_ptr<fx::codegen> backend;
 ComPtr<ID3D11Device> device;ComPtr<ID3D11DeviceContext> context;
 ComPtr<ID3D11Buffer> constants;ComPtr<ID3D11RasterizerState> raster;ComPtr<ID3D11DepthStencilState> no_depth;
 std::map<std::string,texture> textures;texture target;
 std::map<std::string,ComPtr<ID3D11VertexShader>> vertex;
 std::map<std::string,ComPtr<ID3D11PixelShader>> fragment;
 std::vector<ComPtr<ID3D11SamplerState>> samplers;
 std::vector<std::byte> uniforms;
 std::vector<std::uint32_t> atlas;
 std::vector<float> host_depth;
 bool rotation_only=false,compact=false;
 int row_mode=0;
 minecome::hud::WorldBounds bounds()const{
  const auto n=width*height;
  return minecome::hud::world_bounds({reinterpret_cast<const std::uint8_t*>(atlas.data()+n),n*4u},width,height);
 }
 void compact_pass(){
  const auto area=bounds();check(area.compact(),"occupied pixels fit compact batch");
  set("McWarpTop",area.top.data(),12);set("McWarpBottom",area.bottom.data(),12);compact=true;
 }
 void row_pass(int mode){
  const auto area=bounds().row_bounds();
  check(!rotation_only&&!compact&&(mode==1||mode==2)&&area.count()>0&&area.count()<=1280*(mode==1?360:504),"occupied rows fit selected batch");
  set("McWarpTop",area.top.data(),12);set("McWarpBottom",area.bottom.data(),12);row_mode=mode;
 }
 void rotation(bool enabled){rotation_only=enabled;b("McWarpRotation",enabled);}
 void panels(int value){set("McPanelFaces",&value,4);}
 texture make_texture(unsigned w,unsigned h,DXGI_FORMAT format,bool output){
  texture t;D3D11_TEXTURE2D_DESC d{};d.Width=w;d.Height=h;d.MipLevels=1;d.ArraySize=1;d.Format=format;d.SampleDesc.Count=1;d.Usage=D3D11_USAGE_DEFAULT;
  d.BindFlags=D3D11_BIND_SHADER_RESOURCE|(output?D3D11_BIND_RENDER_TARGET:0);hr(device->CreateTexture2D(&d,nullptr,&t.object),"texture");
  hr(device->CreateShaderResourceView(t.object.Get(),nullptr,&t.srv),"SRV");if(output)hr(device->CreateRenderTargetView(t.object.Get(),nullptr,&t.rtv),"RTV");return t;
 }
 effect(const std::filesystem::path &path,unsigned w,unsigned h,bool production,D3D_DRIVER_TYPE driver=D3D_DRIVER_TYPE_WARP,bool prior=false,unsigned scale=1):width(w),height(h),output_width(w*scale),output_height(h*scale),tanx(float(w)/h),atlas(std::size_t(w)*h*3),host_depth(std::size_t(output_width)*output_height,1.f){
  fx::preprocessor pp;pp.add_include_path(path.parent_path());
  for(const auto &[name,value]:std::map<std::string,std::string>{{"__RESHADE__","60800"},{"__RESHADE_PERMUTATION__","0"},{"__RESHADE_PERFORMANCE_MODE__","0"},{"__RENDERER__","45056"},{"BUFFER_WIDTH",std::to_string(output_width)},{"BUFFER_HEIGHT",std::to_string(output_height)},{"BUFFER_RCP_WIDTH","(1.0 / BUFFER_WIDTH)"},{"BUFFER_RCP_HEIGHT","(1.0 / BUFFER_HEIGHT)"},{"BUFFER_COLOR_BIT_DEPTH","8"},{"BUFFER_COLOR_SPACE","1"}})pp.add_macro_definition(name,value);
  if(!production){pp.add_macro_definition("MINECOME_WORLD_SOURCE_WIDTH",std::to_string(w));pp.add_macro_definition("MINECOME_WORLD_SOURCE_HEIGHT",std::to_string(h));}
  const bool preprocessed=pp.append_file(path);check(preprocessed,"FX preprocessing: "+pp.errors());
  backend.reset(fx::create_codegen_dxbc(50,false,false,1));fx::parser parser;
  const bool parsed=parser.parse(pp.output(),backend.get());check(parsed,"actual FX parsing: "+parser.errors());
  const auto &m=backend->module();check(m.techniques.size()==5&&m.techniques[0].name=="MineComeWorldWarp"&&m.techniques[1].name=="MineComeCompactWarp"&&m.techniques[2].name=="MineComeHalfRows"&&m.techniques[3].name=="MineComeWideRows"&&m.techniques[4].name=="MineComeHud","actual warp-before-HUD technique order");
  const unsigned pass_count=prior?2:1;
  for(unsigned k:{2u,3u}){
   const unsigned capacity=k==2?w*h*6/2:w*h*6*7/10;
   const auto &passes=m.techniques[k].passes;
   check(passes.size()==pass_count&&passes[0].num_vertices==capacity,"row batch capacity");
  }
  check(m.techniques[1].passes.size()==pass_count&&m.techniques[1].passes[0].num_vertices==w*h*6/4,"compact batch capacity");
  check(m.techniques[0].passes.size()==pass_count&&m.techniques[0].passes[0].num_vertices==w*h*6,"actual source-grid draw count");
  D3D_FEATURE_LEVEL level{};const D3D_FEATURE_LEVEL requested=D3D_FEATURE_LEVEL_11_0;
  hr(D3D11CreateDevice(nullptr,driver,nullptr,0,&requested,1,D3D11_SDK_VERSION,&device,&level,&context),"headless D3D11 device");
  for(const auto &[name,type]:m.entry_points){std::string code,assembly,errors;check(backend->assemble_code_for_entry_point(name,code,assembly,errors),"actual FX DXBC "+name+": "+errors);
   if(type==fx::shader_type::vertex)hr(device->CreateVertexShader(code.data(),code.size(),nullptr,&vertex[name]),"actual FX vertex shader");
   else if(type==fx::shader_type::pixel)hr(device->CreatePixelShader(code.data(),code.size(),nullptr,&fragment[name]),"actual FX pixel shader");else throw std::runtime_error("unexpected FX stage");}
  for(const auto &t:m.textures){
   if(t.semantic.rfind("MINECOME_HUD_",0)==0)textures[t.unique_name]=make_texture(w,h*3,DXGI_FORMAT_R8G8B8A8_UNORM,false);
   else if(t.semantic=="DEPTH")textures[t.unique_name]=make_texture(output_width,output_height,DXGI_FORMAT_R32_FLOAT,false);
   else{check(t.semantic.empty()&&t.width==output_width&&t.height==output_height,"actual internal target dimensions");textures[t.unique_name]=make_texture(t.width,t.height,static_cast<DXGI_FORMAT>(t.format),true);}}
  target=make_texture(output_width,output_height,DXGI_FORMAT_R32G32B32A32_FLOAT,true);
  for(const auto &s:m.samplers){D3D11_SAMPLER_DESC d{};d.Filter=static_cast<D3D11_FILTER>(s.filter);d.AddressU=static_cast<D3D11_TEXTURE_ADDRESS_MODE>(s.address_u);d.AddressV=static_cast<D3D11_TEXTURE_ADDRESS_MODE>(s.address_v);d.AddressW=static_cast<D3D11_TEXTURE_ADDRESS_MODE>(s.address_w);d.MinLOD=s.min_lod;d.MaxLOD=s.max_lod;d.MipLODBias=s.lod_bias;d.MaxAnisotropy=1;d.ComparisonFunc=D3D11_COMPARISON_NEVER;ComPtr<ID3D11SamplerState> state;hr(device->CreateSamplerState(&d,&state),"sampler");samplers.push_back(state);}
  uniforms.resize((m.total_uniform_size+15)&~15u);for(const auto &u:m.uniforms)if(u.has_initializer_value){check(u.size<=sizeof(u.initializer_value.as_uint),"bounded scalar/vector uniform initializer");std::memcpy(uniforms.data()+u.offset,u.initializer_value.as_uint,u.size);}
  D3D11_BUFFER_DESC cb{};cb.ByteWidth=static_cast<UINT>(uniforms.size());cb.Usage=D3D11_USAGE_DEFAULT;cb.BindFlags=D3D11_BIND_CONSTANT_BUFFER;hr(device->CreateBuffer(&cb,nullptr,&constants),"uniform buffer");
  D3D11_RASTERIZER_DESC rs{};rs.FillMode=D3D11_FILL_SOLID;rs.CullMode=D3D11_CULL_NONE;rs.DepthClipEnable=true;hr(device->CreateRasterizerState(&rs,&raster),"rasterizer");
  D3D11_DEPTH_STENCIL_DESC ds{};ds.DepthEnable=false;hr(device->CreateDepthStencilState(&ds,&no_depth),"no hardware depth, matching ReShade FX");
  defaults();
 }
 void set(const char *name,const void *data,std::size_t size){const auto &m=backend->module();const auto it=std::find_if(m.uniforms.begin(),m.uniforms.end(),[&](const auto &u){return u.name==name;});check(it!=m.uniforms.end()&&size<=it->size,"uniform "+std::string(name));std::memcpy(uniforms.data()+it->offset,data,size);}
 void f(const char *name,std::initializer_list<float> values){set(name,values.begin(),values.size()*sizeof(float));}
 void b(const char *name,bool value){const std::uint32_t v=value?1:0;set(name,&v,4);}
 void defaults(){
  rotation(false);compact=false;row_mode=0;panels(0);
  b("McWarpSurround",false);
  // The optional historical hardware comparison takes an older shader.
  const auto &vars=backend->module().uniforms;
  if(std::any_of(vars.begin(),vars.end(),[](const auto &u){return u.name=="McWarpDepthOffset";}))f("McWarpDepthOffset",{0,0});
  b("McHudActive",true);b("McHudLayers",true);b("McWorldWarpReady",true);b("McHostDepthReady",true);b("McHostDepthAvailable",true);b("McHudCursorVisible",false);
  f("McHudRect",{0,0,1,1});f("McGuestProjection",{.05f,512});f("McWarpSourceOrigin",{0,0,0});f("McWarpSourceForward",{0,1,0});f("McWarpSourceUp",{0,0,1});f("McWarpSourceTanHalf",{tanx,1});
  f("McWarpTargetOrigin",{0,0,0});f("McWarpTargetRight",{1,0,0});f("McWarpTargetForward",{0,1,0});f("McWarpTargetUp",{0,0,1});
  f("McWarpClipX",{1/tanx,0,0,0});f("McWarpClipY",{0,1,0,0});f("McWarpClipZ",{0,0,100.f/99.9f,-10.f/99.9f});f("McWarpClipW",{0,0,1,0});
  f("McHostProjection",{100.f/99.9f,-.1f/99.9f,100,0});f("McHostNearest",{100.f/99.9f,-.1f/99.9f,1,0});
 }
 void clear(){std::fill(atlas.begin(),atlas.end(),0);std::fill(atlas.begin()+width*height*2,atlas.end(),0x3f800000u);std::fill(host_depth.begin(),host_depth.end(),1.f);defaults();for(unsigned y=1;y<3;++y)for(unsigned x=1;x<5;++x)atlas[y*width+x]=green8;}
 void patch(unsigned x,unsigned y,unsigned w,unsigned h,float depth,std::uint32_t color){const float raw=512.f*(depth-.05f)/(depth*(512.f-.05f));std::uint32_t bits;std::memcpy(&bits,&raw,4);for(unsigned j=y;j<y+h;++j)for(unsigned i=x;i<x+w;++i){atlas[(height+j)*width+i]=color;atlas[(height*2+j)*width+i]=bits;}}
 std::vector<pixel> render(bool reverse=false,double *gpu_ms=nullptr,bool readback=true){
  const auto &m=backend->module();for(const auto &t:m.textures){auto &resource=textures.at(t.unique_name);if(t.semantic.rfind("MINECOME_HUD_",0)==0)context->UpdateSubresource(resource.object.Get(),0,nullptr,atlas.data(),width*4,0);else if(t.semantic=="DEPTH")context->UpdateSubresource(resource.object.Get(),0,nullptr,host_depth.data(),output_width*4,0);}
  context->UpdateSubresource(constants.Get(),0,nullptr,uniforms.data(),0,0);ID3D11Buffer *cb=constants.Get();context->VSSetConstantBuffers(0,1,&cb);context->PSSetConstantBuffers(0,1,&cb);context->RSSetState(raster.Get());context->OMSetDepthStencilState(no_depth.Get(),0);
  D3D11_VIEWPORT viewport{0,0,float(output_width),float(output_height),0,1};context->RSSetViewports(1,&viewport);context->ClearRenderTargetView(target.rtv.Get(),&background.r);
  ComPtr<ID3D11Query> disjoint,begin,end;
  if(gpu_ms){D3D11_QUERY_DESC q{D3D11_QUERY_TIMESTAMP_DISJOINT,0};hr(device->CreateQuery(&q,&disjoint),"GPU disjoint query");q.Query=D3D11_QUERY_TIMESTAMP;hr(device->CreateQuery(&q,&begin),"GPU begin timestamp");hr(device->CreateQuery(&q,&end),"GPU end timestamp");context->Begin(disjoint.Get());context->End(begin.Get());}
  const auto &chosen=m.techniques[compact?1:row_mode?1+row_mode:0];
  for(const auto &tech:m.techniques)for(const auto &p:tech.passes){
   if(tech.name!="MineComeHud"&&(rotation_only||&tech!=&chosen))continue;
   ID3D11ShaderResourceView *empty[16]{};context->VSSetShaderResources(0,16,empty);context->PSSetShaderResources(0,16,empty);
   auto &out=p.render_target_names[0].empty()?target:textures.at(p.render_target_names[0]);ID3D11RenderTargetView *rt=out.rtv.Get();context->OMSetRenderTargets(1,&rt,nullptr);if(p.clear_render_targets){const float zero[4]{};context->ClearRenderTargetView(rt,zero);}
   D3D11_BLEND_DESC bd{};auto &r=bd.RenderTarget[0];r.BlendEnable=p.blend_enable[0];r.SrcBlend=blend(p.source_color_blend_factor[0]);r.DestBlend=blend(p.dest_color_blend_factor[0]);r.BlendOp=static_cast<D3D11_BLEND_OP>(p.color_blend_op[0]);r.SrcBlendAlpha=blend(p.source_alpha_blend_factor[0]);r.DestBlendAlpha=blend(p.dest_alpha_blend_factor[0]);r.BlendOpAlpha=static_cast<D3D11_BLEND_OP>(p.alpha_blend_op[0]);r.RenderTargetWriteMask=p.render_target_write_mask[0];ComPtr<ID3D11BlendState> bs;hr(device->CreateBlendState(&bd,&bs),"actual pass blend");context->OMSetBlendState(bs.Get(),nullptr,0xffffffff);
   for(const auto &binding:p.texture_bindings){auto *view=textures.at(m.samplers.at(binding.index).texture_name).srv.Get();context->VSSetShaderResources(binding.entry_point_binding,1,&view);context->PSSetShaderResources(binding.entry_point_binding,1,&view);}
   for(const auto &binding:p.sampler_bindings){auto *s=samplers.at(binding.index).Get();context->VSSetSamplers(binding.entry_point_binding,1,&s);context->PSSetSamplers(binding.entry_point_binding,1,&s);}
   context->VSSetShader(vertex.at(p.vs_entry_point).Get(),nullptr,0);context->PSSetShader(fragment.at(p.ps_entry_point).Get(),nullptr,0);context->IASetInputLayout(nullptr);context->IASetPrimitiveTopology(static_cast<D3D11_PRIMITIVE_TOPOLOGY>(p.topology));
   if(reverse&&tech.name=="MineComeWorldWarp"){
    // SV_VertexID excludes Draw.StartVertexLocation; explicit index values
    // reverse surface submission without altering the actual compiled kernel.
    std::vector<unsigned> indices;indices.reserve(width*height*6);for(unsigned id=width*height;id-->0;)for(unsigned v=0;v<6;++v)indices.push_back(id*6+v);
    D3D11_BUFFER_DESC ib{};ib.ByteWidth=UINT(indices.size()*sizeof(unsigned));ib.Usage=D3D11_USAGE_IMMUTABLE;ib.BindFlags=D3D11_BIND_INDEX_BUFFER;D3D11_SUBRESOURCE_DATA data{indices.data(),0,0};ComPtr<ID3D11Buffer> index;hr(device->CreateBuffer(&ib,&data,&index),"reversed source-pixel order");context->IASetIndexBuffer(index.Get(),DXGI_FORMAT_R32_UINT,0);context->DrawIndexed(UINT(indices.size()),0,0);
   }else context->Draw(p.num_vertices,0);
  }
  if(gpu_ms){context->End(end.Get());context->End(disjoint.Get());context->Flush();D3D11_QUERY_DATA_TIMESTAMP_DISJOINT frequency{};const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(5);HRESULT status;
   while((status=context->GetData(disjoint.Get(),&frequency,sizeof(frequency),0))==S_FALSE){check(std::chrono::steady_clock::now()<deadline,"bounded GPU query completion");Sleep(1);}hr(status,"GPU disjoint result");UINT64 first{},last{};hr(context->GetData(begin.Get(),&first,sizeof(first),0),"GPU begin result");hr(context->GetData(end.Get(),&last,sizeof(last),0),"GPU end result");check(!frequency.Disjoint&&frequency.Frequency>0&&last>=first,"valid GPU timing interval");*gpu_ms=1000.0*double(last-first)/frequency.Frequency;}
  context->OMSetRenderTargets(0,nullptr,nullptr);if(!readback)return {};
  D3D11_TEXTURE2D_DESC desc{};target.object->GetDesc(&desc);desc.Usage=D3D11_USAGE_STAGING;desc.BindFlags=0;desc.CPUAccessFlags=D3D11_CPU_ACCESS_READ;ComPtr<ID3D11Texture2D> staging;hr(device->CreateTexture2D(&desc,nullptr,&staging),"readback texture");context->CopyResource(staging.Get(),target.object.Get());D3D11_MAPPED_SUBRESOURCE mapped{};hr(context->Map(staging.Get(),0,D3D11_MAP_READ,0,&mapped),"actual GPU readback");std::vector<pixel> output(std::size_t(output_width)*output_height);for(unsigned y=0;y<output_height;++y)std::memcpy(output.data()+y*output_width,static_cast<const char *>(mapped.pData)+y*mapped.RowPitch,output_width*sizeof(pixel));context->Unmap(staging.Get(),0);return output;
 }
};
unsigned count(const std::vector<pixel> &image,pixel value){return unsigned(std::count_if(image.begin(),image.end(),[&](pixel p){return same(p,value);}));}
float centroid(const std::vector<pixel> &image,unsigned width,pixel value){double sum=0;unsigned n=0;for(std::size_t i=0;i<image.size();++i)if(same(image[i],value)){sum+=i%width;++n;}check(n>0,"rendered colour exists");return float(sum/n);}
void hud(const std::vector<pixel> &image,unsigned width){for(unsigned y=1;y<3;++y)for(unsigned x=1;x<5;++x)check(same(image[y*width+x],green),"unchanged HUD overlay pixel");}
void cpu_guards(){
 using namespace minecome::host_depth;sample s{};s.position={0,0,0,1};s.right={1,0,0,0};s.front={0,-1,0,0};s.up={0,0,1,0};s.far_metres=100;s.captured_unix_ms=1000;s.ratio={100.f/99.9f,-.1f/99.9f,0,0};
 s.projection={1.f/(1280.f/720),0,.002f,0,0,1,-.003f,0,0,0,100.f/99.9f,-10.f/99.9f,0,0,1,0};expected_view v{1280,720,{0,0,0},{0,1,0},{0,0,1},float(std::acos(-1.)/2),1000};
 auto t=minecome::world_reprojection::make(s,v,1280,720,1000,1100);check(t.has_value(),"actual transform helper accepts canonical row-major lens");check(std::abs(t->clip[0][2]-.002f)<1e-6&&std::abs(t->clip[1][2]+.003f)<1e-6,"actual jitter rows retained");
 {
  auto pair=s;pair.viewport={0,0,1280,720,0,1};pair.resolved_centre=std::array<float,2>{.001f,-.002f};
  auto corrected=minecome::world_reprojection::make(pair,v,1280,720,1000,1100);
  check(corrected&&corrected->paired_lens&&corrected->clip[0][2]==.001f&&corrected->clip[1][2]==-.002f&&
        std::abs(corrected->depth_uv[0]-.0005f)<1e-7f&&std::abs(corrected->depth_uv[1]-.0005f)<1e-7f,
        "separate raster rays retain asymmetric off-axis display lens and signed depth UV");
  pair.resolved_centre=std::array<float,2>{0,0};
  auto fallback=minecome::world_reprojection::make(pair,v,1280,720,1000,1100);
  check(fallback&&!fallback->paired_lens&&fallback->clip==t->clip&&fallback->depth_uv==t->depth_uv,
        "unconfirmed multi-texel lens change never substitutes a different projection");
 }
 check(t->rotation_only,"stationary camera bypasses both geometry passes");
 auto step=s;step.position[0]=.001f;
 auto moved=minecome::world_reprojection::make(step,v,1280,720,1000,1100);
 check(moved&&!moved->rotation_only,"even a millimetre of translation preserves geometry");
 using minecome::world_reprojection::strip_outside;
 std::array<vec4,5> crops{};crops.fill({.375f,.375f,.25f,.25f});
 constexpr unsigned all=32768u|1u|(2u<<3)|(3u<<6)|(4u<<9)|(5u<<12);
 check(strip_outside(*moved,all,crops,.05f),"all five side cones miss after small translation");
 check(!strip_outside(*moved,0,crops,.05f)&&!strip_outside(*moved,32768,crops,.05f),"legacy and full-height images keep both bands");
 check(!strip_outside(*t,all,crops,.05f),"rotation uses original inverse sampling");
 auto translated=*moved;translated.target_position={0,-.2f,0};
 check(!strip_outside(translated,32768|3,crops,.05f),"near rear texel can become visible after moving back");
 check(strip_outside(translated,32768|3,crops,.4f),"farther rear texels still behind eye");
 auto cut=*moved;cut.target_forward={0,-1,0};cut.target_right={-1,0,0};
 check(!strip_outside(cut,all,crops,.05f),"turn reveals rear crop of same resident image");
 crops[0]={0,0,1,1};
 check(!strip_outside(*moved,32768|1,crops,.05f),"panel touching jittered target edge stays eligible");
 crops[0]={.375f,.375f,.25f,.25f};
 crops[4]={.4f,.875f,.2f,.125f};
 check(!strip_outside(*moved,all,crops,.05f),"visible edge in last panel prevents rejection");
 auto column=s;column.projection_row_major=false;for(unsigned r=0;r<4;++r)for(unsigned c=0;c<4;++c)column.projection[c*4+r]=s.projection[r*4+c];auto tc=minecome::world_reprojection::make(column,v,1280,720,1000,1100);check(tc&&tc->clip==t->clip,"reflected column-major packing matches row-major");
 auto negative=s;for(unsigned r=0;r<4;++r)negative.projection[r*4+2]*=-1;auto tn=minecome::world_reprojection::make(negative,v,1280,720,1000,1100);check(tn&&tn->clip==t->clip,"negative local camera Z convention canonicalized");
 auto bad=s;bad.projection[10]+=.01f;check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100),"projection incompatible with actual depth equation rejected");
 check(!minecome::world_reprojection::make(s,v,640,360,1000,1100),"production guard refuses rescaled source grid");check(!minecome::world_reprojection::make(s,v,1280,720,1101,1100),"future image rejected");check(!minecome::world_reprojection::make(s,v,1280,720,849,1100),"stale image rejected");
 bad=s;bad.captured_unix_ms=1101;check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100),"future native sample rejected");bad.captured_unix_ms=849;check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100),"stale native sample rejected");auto old=v;old.captured_unix_ms=749;check(!minecome::world_reprojection::make(s,old,1280,720,1000,1100),"source camera expired at image capture rejected");old.captured_unix_ms=1101;check(!minecome::world_reprojection::make(s,old,1280,720,1000,1100),"future source camera rejected");
 old=v;old.captured_unix_ms=800;check(!fresh(old,1100)&&minecome::world_reprojection::make(s,old,1280,720,1000,1100).has_value(),"captured source remains usable for current-view warp without renewing original camera lease");
 old.captured_unix_ms=750;check(minecome::world_reprojection::make(s,old,1280,720,1000,1250).has_value(),"independent capture and presentation leases accept their exact250ms boundaries");
 old.captured_unix_ms=1001;check(!minecome::world_reprojection::make(s,old,1280,720,1000,1100),"camera newer than its captured image rejected even if fresh now");
 bad=s;bad.position[0]=4.01f;check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100),"teleport rejected");
 bad=s;bad.position[0]=1.5f;const float a=55.f*float(std::acos(-1.))/180;bad.front={-std::sin(a),-std::cos(a),0,0};bad.right={std::cos(a),-std::sin(a),0,0};check(minecome::world_reprojection::make(bad,v,1280,720,1000,1100).has_value(),"fast Creative turn and translation");
 bad.front={0,1,0,0};bad.right={-1,0,0,0};check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100),"opposite camera cut rejected");
 check(minecome::world_reprojection::make(bad,v,1280,720,1000,1100,true).has_value(),"opposite camera with captured rear face");
 bad.position[0]=4.01f;check(!minecome::world_reprojection::make(bad,v,1280,720,1000,1100,true),"surround still rejects teleport");
 check(!minecome::world_reprojection::make(s,v,1280,720,1000,1251,true),"surround still rejects stale capture");
}

void check_compact(effect &e,const std::vector<pixel> &reference){
 e.compact_pass();const auto compact=e.render();e.compact=false;
 check(std::equal(compact.begin(),compact.end(),reference.begin(),[](pixel a,pixel b){return same(a,b);}),"compact and full passes agree at every pixel");
}
// Compare every applicable row pass to the full draw with the same
// source, camera and depth. The smaller input must also fit the wide pass.
void check_rows(effect &e,const std::vector<pixel> &reference,unsigned (&counts)[2]){
 const auto area=e.bounds().row_bounds();
 for(int mode:{1,2}){
  if(!area.count()||area.count()>1280*(mode==1?360:504))continue;
  e.row_pass(mode);const auto image=e.render();e.row_mode=0;
  check(image.size()==reference.size()&&!std::memcmp(image.data(),reference.data(),image.size()*sizeof(pixel)),
        "row mode "+std::to_string(mode)+" and full passes are bit-identical");
  ++counts[mode-1];
 }
}
void surround_turn(effect &e,bool rotate){
 // Isolate the six different frusta. Each carries a rectangle displaced
 // rightwards and upwards in its OWN camera to catch rotations and mirroring.
 struct face {unsigned x,y,w,h;std::array<float,3> f,r,u;float tx,ty;};
 const float a=e.tanx;
 const face views[]={
  {0,0,1280,560,{0,1,0},{1,0,0},{0,0,1},a,1},
  {0,560,256,160,{1,0,0},{0,-1,0},{0,0,1},1/a,1/a},
  {256,560,256,160,{-1,0,0},{0,1,0},{0,0,1},1/a,1/a},
  {512,560,256,160,{0,-1,0},{-1,0,0},{0,0,1},a,1},
  {768,560,256,160,{0,0,1},{1,0,0},{0,-1,0},a,1},
  {1024,560,256,160,{0,0,-1},{1,0,0},{0,1,0},a,1}};
 for(const auto &v:views){
  if(!rotate && v.y){
   minecome::world_reprojection::transform target;
   target.source_forward={0,1,0};target.source_up={0,0,1};target.source_tan_half={a,1};
   target.target_position={.001f,0,0};target.target_forward=v.f;target.target_right=v.r;target.target_up=v.u;
   target.clip[0][0]=1/a;target.clip[1][1]=1;target.clip[3][2]=1;
   std::array<minecome::host_depth::vec4,5> regions{};
   regions[0]={.5f,.5f,.25f,.25f};
   check(!minecome::world_reprojection::strip_outside(target,32768|(v.x/256+1),regions,.05f),"visible face of translated camera retained");
  }
  e.clear();e.b("McWarpSurround",true);e.rotation(rotate);
  e.patch(v.x+5*v.w/8-4,v.y+3*v.h/8-4,8,8,4,red8);
  e.set("McWarpTargetForward",v.f.data(),12);e.set("McWarpTargetRight",v.r.data(),12);e.set("McWarpTargetUp",v.u.data(),12);
  const auto image=e.render();hud(image,e.width);
  double x=0,y=0,n=0;
  for(unsigned i=0;i<image.size();++i)if(same(image[i],red)){x+=i%e.width+.5;y+=i/e.width+.5;++n;}
  check(n>5&&std::abs(x/n-640*(1+.25*v.tx/a))<1&&std::abs(y/n-360*(1-.25*v.ty))<1,"correct off-centre surround face reprojection");
 }
 // Adjacent blocks straddling the front/right boundary are contiguous
 // even while the old forward direction points outside the new view.
 e.clear();e.b("McWarpSurround",true);e.rotation(rotate);
 e.patch(1264,260,16,40,4,red8);e.patch(0,72+560,12,16,4*a,blue8);
 float f=1/std::sqrt(1+a*a);
 e.f("McWarpTargetForward",{a*f,f,0});e.f("McWarpTargetRight",{f,-a*f,0});
 const auto seam=e.render();
 if(!rotate)check_compact(e,seam);
 for(unsigned x=637;x<643;++x)check(same(seam[360*1280+x],x<640?red:blue),"no crack at adjacent surround tile boundary");
 // Two cropped tiles reassemble the centre of a rear-facing patch, with
 // physically adjacent pixels on opposite sides of the crop boundary.
 e.clear();e.b("McWarpSurround",true);e.rotation(rotate);
 e.panels(32768+3+3*8);
 e.f("McPanel0",{.25,.25,.25,.5});e.f("McPanel1",{.5,.25,.25,.5});
 e.f("McWarpTargetForward",{0,-1,0});e.f("McWarpTargetRight",{-1,0,0});
 e.patch(0,560,256,160,4,red8);e.patch(256,560,256,160,4,blue8);
 const auto crops=e.render();
 check(count(crops,red)==320*360&&count(crops,blue)==320*360,"adaptive rear crop size and clipping");
 for(unsigned x=320;x<960;x++)check(same(crops[360*1280+x],x<640?red:blue),"adaptive seam and handedness");
 std::fill(e.host_depth.begin(),e.host_depth.end(),100.f/99.9f-.1f/99.9f*100/2);
 auto blocked=e.render();check(!count(blocked,red)&&!count(blocked,blue),"native foreground occludes cropped views");
 if(!rotate)check_compact(e,blocked);
 // At 1:1 the point-sampled rear view must resolve a pattern at the
 // single-pixel limit, including the very first and last column.
 e.clear();e.b("McWarpSurround",true);e.rotation(rotate);e.panels(32768+3);
 e.f("McPanel0",{.4f,.4f,.2f,.2f});
 e.f("McWarpTargetForward",{0,-1,0});e.f("McWarpTargetRight",{-1,0,0});
 for(unsigned x=0;x<256;x++)e.patch(x,560,1,160,4,x%2?red8:blue8);
 if(!rotate){
  minecome::world_reprojection::transform view;
  view.source_forward={0,1,0};view.source_up={0,0,1};view.source_tan_half={a,1};
  view.target_position={0,-.001f,0};view.target_forward={0,1,0};view.target_right={1,0,0};view.target_up={0,0,1};
  view.clip[0][0]=1/a;view.clip[1][1]=1;view.clip[3][2]=1;
  std::array<minecome::host_depth::vec4,5> regions{};regions[0]={.4f,.4f,.2f,.2f};
  auto aim=[&]{
   e.set("McWarpTargetOrigin",view.target_position.data(),12);
   e.set("McWarpTargetForward",view.target_forward.data(),12);
   e.set("McWarpTargetRight",view.target_right.data(),12);
   return minecome::world_reprojection::strip_outside(view,32768+3,regions,.05f);
  };
  check(aim(),"rejected strip is entirely behind translated eye");
  const auto offscreen=e.render();hud(offscreen,e.width);
  check(count(offscreen,red)==0&&count(offscreen,blue)==0,"unmodified shader agrees rear strip is invisible");
  view.target_forward={0,-1,0};view.target_right={-1,0,0};
  check(!aim(),"turn re-enables same striped atlas before new upload");
 }
 const auto stripes=e.render();
 for(unsigned x=0;x<256;x++)check(same(stripes[360*1280+512+x],x%2?red:blue),"sharp alternating rear texels");
 if(!rotate)check_compact(e,stripes);
 e.clear();e.rotation(rotate);e.b("McWarpSurround",true);e.panels(32768);
 e.patch(640,680,8,8,5,red8);
 check(count(e.render(),red)==64,"unoccupied sides recover full-height primary");
 std::cout<<"SURROUND_TURN_PASS faces=6 seam=true adaptive=true rotation="<<rotate<<"\n";
}
// Freeze a synthetic five-build scene for the entire sequence. The rear
// wall spans nonconsecutive atlas slots. The next rear build leaves a gap.
// The reference knows only the walls in metres, never their panel layout.
void separated_builds(effect &e){
 using namespace minecome::host_depth;
 e.clear();e.b("McWarpSurround",true);e.f("McWarpSourceTanHalf",{1,.5625f});
 constexpr int faces=32768|3|(1<<3)|(3<<6)|(2<<9)|(3<<12);
 e.panels(faces);
 constexpr std::array<vec4,5> crops{{
  {.125f,.25f,.25f,.5f},{.25f,.3125f,.125f,.5f},{.75f,.3125f,.125f,.375f},
  {.25f,.125f,.5f,.5f},{.375f,.25f,.25f,.5f}}};
 // Offset the stripes by a quarter-period and invert the top quarter.
 // A flipped panel or a one-texel phase offset then changes the pattern.
 auto paint=[&](unsigned x,unsigned y,unsigned h,unsigned stripe,float depth){
  for(unsigned i=0;i<256;++i){
   const bool odd=((i+stripe/4)/stripe)%2;
   e.patch(x+i,y,1,h/4,depth,odd?red8:blue8);
   e.patch(x+i,y+h/4,1,h-h/4,depth,odd?blue8:red8);
  }
 };
 paint(512,252,56,4,10);
 for(unsigned slot=0;slot<crops.size();++slot){
  e.set(("McPanel"+std::to_string(slot)).c_str(),crops[slot].data(),16);
  paint(256*slot,560,160,(slot==1||slot==2)?8:4,slot==3?4.f:8.f);
 }
 struct wall {double nx,ny,distance,left,right,base,top;};
 constexpr wall builds[]={
  {0,1,10,-2,2,-.5625,.5625}, {0,-1,8,-6,2,-2.25,2.25},
  {0,-1,8,4,6,-1.6875,1.6875}, {1,0,8,-4,-2,-1.6875,2.8125}, {-1,0,4,-2,2,-1.6875,.5625}};
 double min_overlap=1,min_detail=1,max_drift=0;
 unsigned frames=0,seam=0,holes=0,soft=0,hits=0;
 for(bool translated:{false,true}){
  e.rotation(!translated);
  if(translated)e.compact_pass();
  const vec3 eye=translated?vec3{.081f,-.043f,.021f}:vec3{};
  e.set("McWarpTargetOrigin",eye.data(),12);
  for(int degrees:{0,180,90,-134,-90,154,123,180}){
   const double yaw=degrees*std::acos(-1.)/180,s=std::sin(yaw),c=std::cos(yaw);
   const float jx=frames%2?.00093f:-.00053f,jy=.0007f;
   e.f("McWarpTargetForward",{float(s),float(c),0});e.f("McWarpTargetRight",{float(c),float(-s),0});
   e.f("McWarpClipX",{1,0,jx,0});e.f("McWarpClipY",{0,1/.5625f,jy,0});
   const auto image=e.render();hud(image,e.width);
   unsigned expected=0,visible=0,matched=0,detail=0;
   double expected_x=0,expected_y=0,visible_x=0,visible_y=0;
   for(unsigned y=0;y<720;++y)for(unsigned x=0;x<1280;++x){
    if(y>=1&&y<3&&x>=1&&x<5)continue; // independent foreground HUD
    const auto p=image[y*1280+x];
    const bool drawn=!same(p,background);
    if(drawn){++visible;visible_x+=x;visible_y+=y;soft+=!same(p,red)&&!same(p,blue);}
    const double r=(x+.5)/640-1-jx,dx=s+c*r,dy=c-s*r,dz=(1-(y+.5)/360-jy)*.5625;
    for(const auto &w:builds){
     const double normal=w.nx*dx+w.ny*dy;
     if(normal<=0)continue;
     const double t=(w.distance-w.nx*eye[0]-w.ny*eye[1])/normal;
     const double h=w.ny*(eye[0]+dx*t)-w.nx*(eye[1]+dy*t),z=eye[2]+dz*t;
     if(h<w.left||h>=w.right||z<w.base||z>=w.top)continue;
     ++expected;expected_x+=x;expected_y+=y;matched+=drawn;
     const bool stripe=int((h-w.left)*16+.25)%2;
     const bool cap=z>w.top-(w.top-w.base)/4;
     detail+=same(p,stripe!=cap?blue:red);
     // The seam goes through one stripe. Any background here is a crack.
     if(&w==&builds[1]&&std::abs(h+2)<.02&&std::abs(z)<2){++seam;holes+=!drawn;}
     break; // These walls occupy disjoint bearings from both eyes.
    }
   }
   check(expected>5000&&visible>5000,"separated builds visible at "+std::to_string(degrees));
   min_overlap=std::min(min_overlap,double(matched)/(expected+visible-matched));
   min_detail=std::min(min_detail,double(detail)/expected);
   max_drift=std::max(max_drift,std::hypot(expected_x/expected-visible_x/visible,expected_y/expected-visible_y/visible));
   ++frames;hits+=expected;
  }
 }
 std::cout<<"SEPARATED_BUILDS builds=5 frozen_frames="<<frames<<" expected_pixels="<<hits<<" min_iou="<<min_overlap
          <<" min_stripe_accuracy="<<min_detail<<" max_centroid_error_px="<<max_drift
          <<" seam_pixels="<<seam<<" seam_holes="<<holes<<" blended_pixels="<<soft<<"\n";
 check(min_overlap>.995&&max_drift<1,"all turning silhouettes follow fixed walls");
 check(min_detail>.99&&soft==0,"sharp correctly phased stripes across all views");
 check(seam>1000&&holes==0,"no cracks at split wall seam");
}
// Reproduce a real fast pitch/yaw change which rejected a perfectly valid
// image in Play. Replay the original lens, positions, rotation and sample ages
// through native admission AND the compiled effect. The patch is centred on a
// fixed point four metres down the original camera ray.
void play_turn(effect &e){
 using namespace minecome::host_depth;
 sample s{};s.position={120.188f,2040.78f,57.8657f,0};s.right={.991588f,-.129431f,-.00000308827f,0};
 s.front={-.113314f,-.86812f,.483248f,0};s.up={.0625501f,.479183f,.875484f,0};
 s.far_metres=8000;s.captured_unix_ms=1991;s.ratio={-.00000625004f,.00000625004f,0,0};
 s.projection={.767327f,0,.0000366139f,0,0,1.36414f,.000887346f,0,0,0,.00000625004f,.0500003f,0,0,-1,0};
 expected_view v{2560,1440,{120.192f,2040.75f,57.9002f},{.240381f,.97028f,-.0278249f},{.00669116f,.0270084f,.999613f},1.26515f,1808};
 const auto warp=minecome::world_reprojection::make(s,v,1280,720,1915,2000);
 check(warp.has_value(),"previously rejected Play view admitted at the recorded 192 ms camera age");
 e.clear();e.patch(e.width/2-3,e.height/2-3,6,6,4,red8);
 const auto set3=[&](const char *name,const vec3 &values){e.set(name,values.data(),12);};
 set3("McWarpSourceOrigin",warp->source_position);set3("McWarpSourceForward",warp->source_forward);set3("McWarpSourceUp",warp->source_up);
 e.set("McWarpSourceTanHalf",warp->source_tan_half.data(),8);
 set3("McWarpTargetOrigin",warp->target_position);set3("McWarpTargetForward",warp->target_forward);set3("McWarpTargetRight",warp->target_right);set3("McWarpTargetUp",warp->target_up);
 const char *names[]={"McWarpClipX","McWarpClipY","McWarpClipZ","McWarpClipW"};
 for(unsigned i=0;i<4;++i)e.set(names[i],warp->clip[i].data(),16);
 const auto image=e.render();hud(image,e.width);
 vec3 relative{};for(unsigned i=0;i<3;++i)relative[i]=v.position[i]-s.position[i]+4*v.forward[i];
 const float z=-relative[0]*s.front[0]-relative[1]*s.front[1]-relative[2]*s.front[2];
 auto project=[&](const vec4 &axis,float focal,float jitter){return focal*(relative[0]*axis[0]+relative[1]*axis[1]+relative[2]*axis[2])/z-jitter;};
 const float expected_x=.5f*e.width*(1+project(s.right,s.projection[0],s.projection[2]));
 const float expected_y=.5f*e.height*(1-project(s.up,s.projection[5],s.projection[6]));
 double x=0,y=0,n=0;
 for(unsigned i=0;i<image.size();++i)if(same(image[i],red)){x+=i%e.width+.5;y+=i/e.width+.5;++n;}
 check(n>10 && std::abs(x/n-expected_x)<1 && std::abs(y/n-expected_y)<1,"Play 28-degree turn keeps the patch on the independently projected fixed point");
 check(same(image[e.width*(e.height/2)+e.width/2],background),"recorded turn leaves no world ghost under the crosshair");
 std::cout<<"PLAY_TURN_PASS centroid_error_px="<<std::hypot(x/n-expected_x,y/n-expected_y)<<" width="<<e.width<<" height="<<e.height<<"\n";
}
// Optional replay of the real, pre-turn Minecraft publication recorded by
// Test-KcdGameplayCameraTurn. This deliberately holds the input image fixed
// while turning the target camera. No fresh guest frame can fill a missing tile.
struct frozen_atlas {
 minecome::host_depth::vec3 origin,forward;
 float tx,ty;
 bool adaptive;
 std::ptrdiff_t pixels;
};
frozen_atlas load_atlas(effect &e,const std::filesystem::path &file){
 using namespace minecome::host_depth;
 std::array<char,256> header{};
 const auto length=e.atlas.size()*sizeof(e.atlas[0]);
 check(std::filesystem::file_size(file)==header.size()+length,"exact camera snapshot length");
 std::ifstream input(file,std::ios::binary);
 e.clear();
 input.read(header.data(),header.size());input.read(reinterpret_cast<char *>(e.atlas.data()),length);
 auto field=[&]<class T>(unsigned at,T &v){std::memcpy(&v,header.data()+at,sizeof(v));};
 auto word=[&](unsigned at){std::uint32_t value{};field(at,value);return value;};
 check(input.good() && !std::memcmp(header.data(),"MCHUDS03",8) && word(8)==3 && word(12)==256 &&
       word(96)==1280 && word(100)==720 && word(104)==5120 && word(108)==length &&
       word(112)==2 && word(116)==1 && word(184)==1,"exact captured surround layout");
 if(word(188)==0x3256434d){
  auto bottom_up=std::vector<std::uint8_t>(length);
  std::memcpy(bottom_up.data(),e.atlas.data(),length);
  minecome::hud::stream::depth_check depth{};
  check(minecome::hud::stream::decode_bottom_up(bottom_up,
      std::span<std::uint8_t>(reinterpret_cast<std::uint8_t *>(e.atlas.data()),length),depth) &&
      depth!=minecome::hud::stream::depth_check::invalid,"decode raw camera atlas");
 }else check(word(188)==0||word(188)==0x3156434d,"unknown capture orientation marker");
 vec3 origin{},forward{},up{};
 float lens{},near_plane{},far_plane{};
 field(136,origin);field(148,forward);field(160,up);field(172,lens);field(176,near_plane);field(180,far_plane);
 check(unit(forward)&&unit(up)&&std::abs(dot(forward,up))<.02f&&std::isfinite(lens)&&
       lens>.05f&&lens<3&&near_plane==.05f&&far_plane==512.f,"captured lens and basis");
 const float ty=std::tan(lens*.5f),tx=ty*1280.f/720;
 e.b("McWarpSurround",true);e.f("McWarpSourceTanHalf",{tx,ty});
 const bool adaptive=word(192)==0x3150434d;
 if(adaptive){
  int faces=32768;
  for(unsigned i=0;i<5;++i){
   auto edge=[&](unsigned n){return int(word(196+i*10+n*2)&65535u);};
   if(!edge(0))continue;
   check(edge(0)<=5&&edge(1)<edge(3)&&edge(2)<edge(4)&&edge(3)<=1024&&edge(4)<=1024,"captured tile bounds");
   faces|=edge(0)<<(i*3);
   e.f(("McPanel"+std::to_string(i)).c_str(),{edge(1)/1024.f,edge(2)/1024.f,(edge(3)-edge(1))/1024.f,(edge(4)-edge(2))/1024.f});
  }
  e.panels(faces);
 }
 e.set("McWarpSourceForward",forward.data(),12);e.set("McWarpSourceUp",up.data(),12);
 e.f("McWarpClipX",{1/tx,0,0,0});e.f("McWarpClipY",{0,1/ty,0,0});
 const auto n=e.width*e.height;
 std::fill_n(e.atlas.begin(),n,0u); // Evaluate only the block layer, under an unobstructed sky.
 const auto pixels=std::count_if(e.atlas.begin()+n+1280*560,e.atlas.begin()+n*2,[](unsigned c){return (c>>24)!=0;});
 return {origin,forward,tx,ty,adaptive,pixels};
}
template<std::size_t N>
void replay_builds(effect &e,const std::filesystem::path &file,const std::array<minecome::host_depth::vec3,N> &centres){
 using namespace minecome::host_depth;
 static_assert(N==1||N==3);
 const auto [origin,forward,tx,ty,adaptive,pixels]=load_atlas(e,file);
 const auto n=e.width*e.height;
 // One frozen frame. Aim at each surveyed centre and also score any
 // neighbours visible in this lens, including partial pillars at the edges.
 constexpr vec3 half{N==1?1.5f:.5f,.5f,1};
 double worst_drift=0,min_overlap=1;
 unsigned total_expected=0,total_visible=0,total_matched=0,total_disagreement=0,magenta=0;
 for(const auto &centre:centres){
 vec3 target{};
 for(unsigned i=0;i<3;++i)target[i]=centre[i]-origin[i];
 const float distance=std::sqrt(dot(target,target));
 check(distance>2 && distance<15,"controlled build distance");
 for(float &v:target)v/=distance;
 const float horizontal=std::hypot(target[0],target[1]);
 check(horizontal>.1f,"horizontal fixture direction");
 const vec3 right{target[1]/horizontal,-target[0]/horizontal,0};
 const vec3 vertical{-target[0]*target[2]/horizontal,-target[1]*target[2]/horizontal,horizontal};
 e.set("McWarpTargetForward",target.data(),12);e.set("McWarpTargetRight",right.data(),12);e.set("McWarpTargetUp",vertical.data(),12);
 e.rotation(true);
 const auto image=e.render();
 e.rotation(false);
 const auto quad_image=e.render();
 if(e.bounds().compact())check_compact(e,quad_image);
 // Independent world-ray/box intersections. A central 300-pixel strip
 // isolates the aimed pillar from its more oblique neighbours.
 unsigned expected=0,visible=0,matched=0,disagreement=0;
 double ex=0,ey=0,ax=0,ay=0,aim_expected=0,aim_visible=0,aim_matched=0;
 for(unsigned i=0;i<n;++i){
  const float x=(float(i%e.width)+.5f)/640-1, y=1-(float(i/e.width)+.5f)/360;
  bool hit=false;
  for(const auto &build:centres){
   float d0=0,d1=512;
   for(unsigned j=0;j<3;++j){
    const float dir=target[j]+x*tx*right[j]+y*ty*vertical[j],c=build[j]-origin[j];
    if(std::abs(dir)<1e-7f){if(std::abs(c)>half[j])d1=-1;continue;}
    const float a=(c-half[j])/dir,b=(c+half[j])/dir;
    d0=std::max(d0,std::min(a,b));d1=std::min(d1,std::max(a,b));
   }
   if(d0<d1){hit=true;break;}
  }
  const auto p=image[i];
  const bool drawn=!same(p,background);
  if constexpr(N==3){
   if(drawn&&p.r>p.g&&p.b>p.g)++magenta;
   if(std::abs(x)*640<150){
    if(hit){++aim_expected;ex+=i%e.width;ey+=i/e.width;}
    if(drawn){++aim_visible;ax+=i%e.width;ay+=i/e.width;}
    aim_matched+=hit&&drawn;
   }
  }
  disagreement+=drawn!=(!same(quad_image[i],background));
  expected+=hit;visible+=drawn;matched+=hit&&drawn;
 }
 const float overlap=float(matched)/std::max(1u,expected+visible-matched);
 if constexpr(N==1){
  const auto angle=std::acos(std::clamp(dot(target,forward),-1.f,1.f))*180/3.14159265;
  std::cout<<"WALL_REPLAY angle="<<angle<<" expected="<<expected<<" visible="<<visible<<" matched="<<matched<<" iou="<<overlap<<" secondary_pixels="<<pixels<<" adaptive="<<adaptive<<" mask_disagreement="<<disagreement<<"\n";
  check(disagreement<expected/100,"rotation and geometry replay agree on wall coverage");
  check(angle>90 && expected>1000 && overlap>(adaptive?.98f:.94f),"real rear-facing wall projects into correct world silhouette");
 }else{
  total_expected+=expected;total_visible+=visible;total_matched+=matched;total_disagreement+=disagreement;
  min_overlap=std::min({min_overlap,double(overlap),aim_matched/std::max(1.,aim_expected+aim_visible-aim_matched)});
  const double drift=aim_expected>1000&&aim_visible>1000?std::hypot(ex/aim_expected-ax/aim_visible,ey/aim_expected-ay/aim_visible):1280.;
  worst_drift=std::max(worst_drift,drift);
 }
 }
 if constexpr(N==3){
  std::cout<<"PILLARS_REPLAY views=3 expected="<<total_expected<<" visible="<<total_visible<<" matched="<<total_matched
           <<" min_iou="<<min_overlap<<" max_centroid_error_px="<<worst_drift<<" secondary_pixels="<<pixels
           <<" adaptive="<<adaptive<<" mask_disagreement="<<total_disagreement<<" magenta_pixels="<<magenta<<"\n";
  check(adaptive&&pixels>1000&&magenta>total_visible*.9,"real magenta pillars in adaptive panels");
  check(total_disagreement<total_expected/100,"rotation and geometry agree on captured pillar coverage");
  check(min_overlap>.97&&worst_drift<2,"three captured pillars follow independent world silhouettes");
 }
}
// Only the courtyard atlas is from Minecraft. This synthetic host depth
// pattern tests point-sampled occlusion, not actual KCD foliage coverage.
struct foreground_score {
 unsigned views=0,covered=0,gaps=0,clear=0,leaks=0,changed=0,nearer=0,differences=0;
 float min_depth=512,max_depth_difference=0;
};
std::vector<float> read_nearest(effect &e,bool prior=false){
 const auto &key=e.backend->module().techniques[0].passes[0].render_target_names[0];
 auto *nearest=e.textures.at(key).object.Get();
 D3D11_TEXTURE2D_DESC desc{};nearest->GetDesc(&desc);
 check(desc.Width==e.output_width&&desc.Height==e.output_height,"depth matches output size");
 check(desc.Format==(prior?DXGI_FORMAT_R32_FLOAT:DXGI_FORMAT_R32G32_FLOAT),"expected depth target format");
 const unsigned stride=prior?1:2;
 desc.Usage=D3D11_USAGE_STAGING;desc.BindFlags=0;desc.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
 ComPtr<ID3D11Texture2D> staging;
 hr(e.device->CreateTexture2D(&desc,nullptr,&staging),"nearest staging");
 e.context->CopyResource(staging.Get(),nearest);
 D3D11_MAPPED_SUBRESOURCE read{};
 hr(e.context->Map(staging.Get(),0,D3D11_MAP_READ,0,&read),"nearest read");
 std::vector<float> winners(std::size_t(desc.Width)*desc.Height);
 for(unsigned y=0;y<desc.Height;++y){
  const auto *row=reinterpret_cast<const float *>(static_cast<const char*>(read.pData)+y*read.RowPitch);
  for(unsigned x=0;x<desc.Width;++x)winners[y*desc.Width+x]=row[x*stride];
 }
 e.context->Unmap(staging.Get(),0);
 return winners;
}
void compare_nearest(effect &e,effect &prior){
 const auto now=read_nearest(e),before=read_nearest(prior,true);
 check(now.size()==before.size()&&!std::memcmp(now.data(),before.data(),now.size()*sizeof(float)),
       "identical depth bits for every output pixel, including transparent holes");
}
void courtyard_foreground(effect &e,const std::vector<pixel> &unobstructed,foreground_score &score,
                          const std::vector<float> &reference,float distance){
 // The test lens has near=.1, far=100. Alternate paired one-pixel
 // stems and wider diagonal leaves with openings to sky and distant ground.
 const auto depth=[](float metres){return 100.f/99.9f-(.1f/99.9f)*100/metres;};
 const float behind=depth(64),nearby=depth(distance);
 for(unsigned y=0;y<e.height;++y)for(unsigned x=0;x<e.width;++x){
  const unsigned stem=(x+y/4+score.views*7)%37;
  const bool leaf=stem>=3&&stem<12&&(y+stem*2)%29<3;
  const bool occludes=stem==0||stem==2||leaf;
  e.host_depth[y*e.width+x]=occludes?nearby:((x+y)%2?behind:1.f);
 }
 const auto area=e.bounds();
 if(area.compact())e.compact_pass();
 else if(area.row_batch())e.row_pass(area.row_batch());
 const auto masked=e.render();e.row_mode=0;e.compact=false;
 // Read the actual depth winner, independently of composited colour.
 // At the edge of a wide lens a wall may pass in front of a 1.5 m
 // stem. Require the entire original pixel there, never a blend.
 const auto winners=read_nearest(e);
 const float cutoff=(-.1f/99.9f)/(nearby-100.f/99.9f)*100+.03f;
 unsigned covered=0,gaps=0,clear=0;
 for(unsigned i=0;i<masked.size();++i){
  const bool block=!same(unobstructed[i],background);
  if(e.host_depth[i]==nearby){
   if(block&&winners[i]>0&&1.f/winners[i]<=cutoff){
    // The rendered surface determines the exact colour. Track disagreement
    // with the analytic wall separately at intersections with the mask.
    if(reference[i]>cutoff)++score.differences;
    score.max_depth_difference=std::max(score.max_depth_difference,std::abs(reference[i]-1.f/winners[i]));
    score.min_depth=std::min(score.min_depth,1.f/winners[i]);
    ++score.nearer;
    score.changed+=std::memcmp(&masked[i],&unobstructed[i],sizeof(pixel))!=0;
    continue;
   }
   if(block&&reference[i]<=cutoff)++score.differences;
   covered+=block;
   score.leaks+=std::memcmp(&masked[i],&background,sizeof(pixel))!=0;
  }else{
   clear+=block;
   // Count a gap only where block detail was present on both sides too.
   if(block&&i%e.width>0&&i%e.width+1<e.width&&e.host_depth[i-1]==nearby&&e.host_depth[i+1]==nearby&&
      !same(unobstructed[i-1],background)&&!same(unobstructed[i+1],background))++gaps;
   score.changed+=std::memcmp(&masked[i],&unobstructed[i],sizeof(pixel))!=0;
  }
 }
 std::fill(e.host_depth.begin(),e.host_depth.end(),1.f);
 check(covered>1000&&clear>10000&&gaps>100,"synthetic foreground crosses courtyard and leaves one-pixel gaps");
 ++score.views;score.covered+=covered;score.gaps+=gaps;score.clear+=clear;
}
// Use the contrast local to a known checker boundary. Comparing the two
// concrete colours across an entire room also measures changes in lighting.
// A crisp edge has nearly all its contrast in one pixel step, even if its
// position shifted slightly between an atlas sample and the target camera.
struct edge_profiles {
 static constexpr unsigned radius=12;
 unsigned total=0,sharp=0,aligned=0;
 void add(const pixel *row,unsigned stride,int sign){
  ++total;
  float luma[2*radius];
  for(unsigned j=0;j<2*radius;++j){
   auto p=row[j*stride];
   if(same(p,background))return; // Missing coverage counts as a miss.
   luma[j]=(p.r+p.g+p.b)*(sign/3.f);
  }
  float contrast=0;
  for(unsigned j=0;j<4;++j)contrast+=.25f*(luma[2*radius-1-j]-luma[j]);
  if(contrast<.12f)return;
  float jump=0;
  int offset=0;
  for(int j=-8;j<=8;++j){
   const auto i=int(radius)+j;
   float diff=luma[i]-luma[i-1];
   if(diff>jump){jump=diff;offset=j;}
  }
  if(jump<.85f*contrast)return;
  ++sharp;
  if(std::abs(offset)<=1)++aligned;
 }
 void scan(const std::vector<pixel> &image,const std::vector<signed char> &labels,unsigned width){
  // Signed labels encode expected black/white and wall identity. Ignore
  // corners and oblique profiles that would cross two checker boundaries.
  for(unsigned j=0;j<image.size();++j){
   const int sign=labels[j];
   if(!sign)continue;
   for(unsigned stride:{1u,width}){
    auto coordinate=stride==1?j%width:j/width;
    auto limit=stride==1?width:image.size()/width;
    if(coordinate<radius||coordinate+radius>limit||labels[j-stride]!=-sign)continue;
    unsigned k=1;
    for(;k<radius;++k)if(labels[j-(k+1)*stride]!=-sign||labels[j+k*stride]!=sign)break;
    if(k==radius)add(&image[j-radius*stride],stride,sign>0?1:-1);
   }
  }
 }
};
void edge_profile_check(){
 std::vector<pixel> line(2*edge_profiles::radius);
 std::vector<signed char> labels(line.size());
 auto probe=[&](int shift,bool blur,bool hole){
  edge_profiles score;
  for(unsigned i=0;i<line.size();++i){
   const int x=int(i)-int(edge_profiles::radius);
   labels[i]=x<0?-1:1;
   float c=blur?std::clamp(.5f+x*.15f,0.f,1.f):float(x>=shift);
   line[i]=(hole&&x==0)?background:pixel{c,c,c,1};
  }
  score.scan(line,labels,unsigned(line.size()));
  check(score.total==1,"one checker boundary");
  return score;
 };
 check(probe(0,false,false).aligned==1,"sharp and aligned edge");
 const auto shifted=probe(3,false,false);
 check(shifted.sharp==1&&shifted.aligned==0,"displaced edge");
 check(!probe(0,true,false).sharp&&!probe(0,false,true).sharp,"soft and missing edges");
}
// Both fixtures contain solid walls on the integer Minecraft grid.
// All ray tests are relative to the local host binding, independent of
// the guest panel crop and the shader's reconstructed world depth.
void replay_courtyard(effect &e,const std::filesystem::path &file,const minecome::host_depth::vec3 &host,effect *prior=nullptr,bool capacity=false){
 using namespace minecome::host_depth;
 const auto scene=load_atlas(e,file);
 if(capacity)edge_profile_check();
 check(scene.adaptive,"courtyard requires a captured adaptive block atlas");
 struct box {vec3 lo,hi;};
 constexpr box courtyard[]={{{-4,-4,2},{-3,4,6}},{{-3,-4,2},{4,-3,6}}};
 constexpr vec3 corners[]={{-3,.5f,4},{.5f,-3,4},{-3,-3,4}};
 // Prepare-NativeDepthFixture -Capacity uses Minecraft (x,y,z) at
 // host (x,-z,y-64). Both turns precede mining the 256th block.
 constexpr box tower[]={{{-4,-4,0},{-3,4,9}},{{3,-4,0},{4,4,9}},
                        {{-3,-4,0},{3,-3,9}},{{-3,3,0},{3,4,9}},
                        {{-1,3,9},{2,4,10}},{{2,-1,0},{3,0,1}}};
 // A recent frame at 180 degrees/sec and 30 ms of motion sees about
 // 5.4 degrees of yaw error. Also check the dirt block at the player's feet.
 constexpr float yaw_error=-.09424778f;
 vec3 recent{};
 recent[0]=scene.origin[0]-host[0]+3.2f*(scene.forward[0]*std::cos(yaw_error)-scene.forward[1]*std::sin(yaw_error));
 recent[1]=scene.origin[1]-host[1]+3.2f*(scene.forward[0]*std::sin(yaw_error)+scene.forward[1]*std::cos(yaw_error));
 recent[2]=scene.origin[2]-host[2]+3.2f*scene.forward[2];
 const vec3 walls[]={{-3,.5f,4},{.5f,-3,4},{3,-.5f,4},{0,3,4},{2,-.5f,.5f},recent};
 const auto arms=capacity?std::span<const box>{tower}:std::span<const box>{courtyard};
 const auto aims=capacity?std::span<const vec3>{walls}:std::span<const vec3>{corners};
 struct score {
  double iou=1,drift=0,checker=1,edge=1,contrast=1,blur=0;
  double sharp=1,aligned=1,recent_sharp=0,recent_aligned=0;
  unsigned profiles=0;
  unsigned expected=0,interior=0,edges=0;
 } results[2];
 unsigned row_checks[2]{};
 foreground_score foreground{},close_foreground{};
 unsigned differing=0,lost=0,gained=0;
 if(prior){
  load_atlas(*prior,file);
  check(prior->uniforms.size()==e.uniforms.size(),"comparable camera constant size");
  const auto &reference=prior->backend->module().uniforms;
  for(const auto &u:e.backend->module().uniforms){
   check(std::any_of(reference.begin(),reference.end(),[&](const auto &v){
    return u.name==v.name&&u.offset==v.offset&&u.size==v.size;
   }),"same camera constant layout for comparison");
  }
 }
 for(unsigned moving=0;moving<2;++moving){
  auto &out=results[moving];
  const vec3 delta=moving?vec3{-.086f,.047f,.02f}:vec3{};
  vec3 eye{};
  for(unsigned j=0;j<3;++j)eye[j]=scene.origin[j]-host[j]+delta[j];
  e.rotation(!moving);
  e.set("McWarpTargetOrigin",delta.data(),12);
  for(const auto &aim:aims){
   vec3 f{};
   for(unsigned j=0;j<3;++j)f[j]=aim[j]-eye[j];
   const float distance=std::sqrt(dot(f,f));
   check(distance>2&&distance<16,"courtyard target in range");
   for(float &v:f)v/=distance;
   const float span=std::hypot(f[0],f[1]);
   check(span>.1f,"courtyard aim has horizontal component");
   const vec3 r{f[1]/span,-f[0]/span,0},u{-f[0]*f[2]/span,-f[1]*f[2]/span,span};
   e.set("McWarpTargetForward",f.data(),12);e.set("McWarpTargetRight",r.data(),12);e.set("McWarpTargetUp",u.data(),12);
   const auto image=e.render();
   if(prior){
    prior->uniforms=e.uniforms;prior->rotation(!moving);
    const auto before=prior->render();
    if(moving)compare_nearest(e,*prior);
    for(unsigned i=0;i<image.size();++i){
     if(!std::memcmp(&before[i],&image[i],sizeof(pixel)))continue;
     ++differing;
     lost+=same(image[i],background)&&!same(before[i],background);
     gained+=!same(image[i],background)&&same(before[i],background);
    }
   }
   if(moving){
    if(e.bounds().compact())check_compact(e,image);
    check_rows(e,image,row_checks);
   }
   std::vector<float> reference(moving?image.size():0,512);
   std::vector<signed char> labels(capacity?image.size():0);
   unsigned expected=0,visible=0,matched=0;
   double ex=0,ey=0,ax=0,ay=0;
   // Histograms include holes separately as misses. Use known interior
   // whites and blacks to compensate for the world's current lighting.
   struct histogram {
    unsigned bins[256]{},count=0,drawn=0;
    double sum=0;
    double mean()const{return sum/std::max(1u,drawn);}
   } tone[2][2]{}; // interior/edge, black/white
   for(unsigned i=0;i<image.size();++i){
    const auto p=image[i];const bool drawn=!same(p,background);
    if(drawn){++visible;ax+=i%e.width;ay+=i/e.width;}
    const float dx=((float(i%e.width)+.5f)/640-1)*scene.tx,dy=(1-(float(i/e.width)+.5f)/360)*scene.ty;
    vec3 ray{};for(unsigned j=0;j<3;++j)ray[j]=f[j]+r[j]*dx+u[j]*dy;
    float nearest=512;int axis=-1;
    for(const auto &arm:arms){
     float entry=0,exit=512;int face=-1;
     for(int j=0;j<3;++j){
      if(std::abs(ray[j])<1e-7f){if(eye[j]<arm.lo[j]||eye[j]>arm.hi[j])exit=-1;continue;}
      const float a=(arm.lo[j]-eye[j])/ray[j],b=(arm.hi[j]-eye[j])/ray[j];
      if(std::min(a,b)>entry){entry=std::min(a,b);face=j;}
      exit=std::min(exit,std::max(a,b));
     }
     if(entry<exit&&entry<nearest){nearest=entry;axis=face;}
    }
    if(moving)reference[i]=nearest;
    if(axis<0)continue;
    ++expected;ex+=i%e.width;ey+=i/e.width;matched+=drawn;
    if(axis==2)continue;
    // Step just inside the solid to resolve integer cell boundaries.
    const float t=nearest+.0001f;
    const float x=eye[0]+ray[0]*t,z=-(eye[1]+ray[1]*t),y=64+eye[2]+ray[2]*t;
    const int row=int(std::floor(y));
    // Score every silhouette pixel, but exclude bricks and dirt from checker colours.
    if(capacity?(row==73||(row==64&&std::floor(x)==2&&std::floor(z)==0)):row==67)continue;
    const bool white=(int(std::floor(x))+int(std::floor(z))+row)%2==0;
    if(capacity)labels[i]=static_cast<signed char>((white?1:-1)*(1+axis*2+(ray[axis]>0)));
    const float h=axis==0?z:x;
    const float border=std::min(std::abs(h-std::round(h)),std::abs(y-std::round(y)));
    auto &bin=tone[border<.15f][white];++bin.count;
    if(drawn){
     const auto level=unsigned(std::clamp(std::round(85*(p.r+p.g+p.b)),0.f,255.f));
     ++bin.bins[level];++bin.drawn;bin.sum+=level;
    }
   }
   check(expected>10000&&visible>10000,"visible courtyard silhouette");
   if(capacity){
    edge_profiles profiles;
    profiles.scan(image,labels,e.width);
    check(profiles.total>1000,"enough checker boundaries for local edge profiles");
    out.profiles+=profiles.total;
    out.sharp=std::min(out.sharp,double(profiles.sharp)/profiles.total);
    out.aligned=std::min(out.aligned,double(profiles.aligned)/profiles.total);
    if(&aim==&aims.back()){
     out.recent_sharp=double(profiles.sharp)/profiles.total;
     out.recent_aligned=double(profiles.aligned)/profiles.total;
    }
   }
   if(moving){
    courtyard_foreground(e,image,close_foreground,reference,.35f);
    courtyard_foreground(e,image,foreground,reference,1.5f);
   }
   out.expected+=expected;
   out.iou=std::min(out.iou,double(matched)/(expected+visible-matched));
   out.drift=std::max(out.drift,std::hypot(ex/expected-ax/visible,ey/expected-ay/visible));
   const double dark=tone[0][0].mean(),light=tone[0][1].mean();
   out.contrast=std::min(out.contrast,(light-dark)/255.);
   for(int edge=0;edge<2;++edge){
    unsigned correct=0,soft=0,count=0;
    for(int white=0;white<2;++white){
     const auto &bin=tone[edge][white];
     check(bin.drawn>1000,"both concrete colours visible");
     count+=bin.count;
     for(unsigned k=0;k<256;++k){
      if((k>(light+dark)/2)==bool(white))correct+=bin.bins[k];
      if(k>dark+.25*(light-dark)&&k<light-.25*(light-dark))soft+=bin.bins[k];
     }
    }
    if(edge){out.edges+=count;out.edge=std::min(out.edge,double(correct)/count);out.blur=std::max(out.blur,double(soft)/count);}
    else{out.interior+=count;out.checker=std::min(out.checker,double(correct)/count);}
   }
  }
 }
 std::cout<<(capacity?"CAPACITY_REPLAY":"COURTYARD_REPLAY")<<" views="<<2*aims.size()<<" secondary_pixels="<<scene.pixels
          <<" occupied_rows="<<e.bounds().row_bounds().count()/1280<<" row_batch="<<e.bounds().row_batch()
          <<" identical_half_views="<<row_checks[0]<<" identical_wide_views="<<row_checks[1]
          <<" strict_foreground_views="<<close_foreground.views<<" strict_covered="<<close_foreground.covered
          <<" strict_leaks="<<close_foreground.leaks<<" strict_changed="<<close_foreground.changed
          <<" synthetic_foreground_views="<<foreground.views<<" covered_block_pixels="<<foreground.covered
          <<" nearer_block_pixels="<<foreground.nearer<<" nearest_crossing_m="<<(foreground.nearer?foreground.min_depth:0)
          <<" crossing_depth_difference_m="<<foreground.max_depth_difference
          <<" analytic_disagreements="<<foreground.differences
          <<" clear_block_pixels="<<foreground.clear<<" one_pixel_gaps="<<foreground.gaps
          <<" occlusion_leaks="<<foreground.leaks<<" outside_changed="<<foreground.changed;
 for(unsigned i=0;i<2;++i){
  const auto &s=results[i];const char *key=i?" translated_":" ";
  std::cout<<key<<"expected="<<s.expected<<key<<"min_iou="<<s.iou<<key<<"max_centroid_error_px="<<s.drift
           <<key<<"interior_pixels="<<s.interior<<key<<"checker_accuracy="<<s.checker<<key<<"edge_pixels="<<s.edges
           <<key<<"edge_accuracy="<<s.edge<<key<<"contrast="<<s.contrast<<key<<"midtone_fraction="<<s.blur;
  if(capacity)std::cout<<key<<"profiles="<<s.profiles<<key<<"single_step="<<s.sharp<<key<<"within_one_px="<<s.aligned
                       <<key<<"recent_single_step="<<s.recent_sharp<<key<<"recent_within_one_px="<<s.recent_aligned;
 }
 std::cout<<"\n";
 if(prior){
  std::cout<<"PASS_COMPARISON pixels="<<6*e.width*e.height<<" different="<<differing
           <<" lost="<<lost<<" gained="<<gained<<" exact_depth_pixels="<<3*e.width*e.height<<"\n";
  check(!lost&&!gained,"courtyard coverage identical to the prior shader");
 }
 check(foreground.views==aims.size()&&foreground.leaks==0&&foreground.changed==0,"synthetic foreground hides only covered courtyard pixels");
 check(close_foreground.views==aims.size()&&close_foreground.nearer==0&&close_foreground.leaks==0&&
       close_foreground.changed==0&&close_foreground.differences==0,"near mask always wins and preserves every gap");
 for(unsigned i=0;i<2;++i){
  const auto &s=results[i];
  check(s.iou>.99&&s.drift<1.0,"courtyard silhouette remains fixed");
  check(s.contrast>.15&&s.checker>.995&&s.edge>.90&&s.blur<.10,"courtyard checker detail retained");
  if(capacity)check(s.recent_sharp>.97&&s.recent_aligned>.85,"recent turning view holds sharp checker edges");
 }
}
std::vector<std::uint32_t> read_world_layers(effect &e,const std::filesystem::path &file){
    const auto length=e.atlas.size()*sizeof(std::uint32_t);
    check(std::filesystem::is_regular_file(file)&&std::filesystem::file_size(file)==length,"three exact world planes");
    std::vector<std::uint8_t> raw(length);
    std::ifstream input(file,std::ios::binary);
    check(bool(input.read(reinterpret_cast<char*>(raw.data()),length)),"complete world capture");
    minecome::hud::stream::depth_check depth{};
    check(minecome::hud::stream::decode_bottom_up(raw,
        std::span<std::uint8_t>(reinterpret_cast<std::uint8_t*>(e.atlas.data()),length),depth)&&
        depth!=minecome::hud::stream::depth_check::invalid,"valid world depth");
    std::fill_n(e.atlas.begin(),e.width*e.height,0u);
    return e.atlas;
}

// Move the *raster* lens through sub-pixel samples on the real 1707x960
// render grid. Independently check the position of the resolved arrow and
// the depth lookup, with both view paths. No extra Minecraft frames.
void resting_arrow(effect &e,const std::filesystem::path &file,float fov){
    using namespace minecome::host_depth;
    check(std::isfinite(fov)&&fov>.05f&&fov<3.f,"bounded arrow field of view");
    e.clear();
    read_world_layers(e,file);
    const float ty=std::tan(fov*.5f),tx=ty*e.width/e.height;
    const auto w=e.output_width,h=e.output_height;
    expected_view v{w,h,{0,0,0},{0,1,0},{0,0,1},fov,1000};
    sample s{};
    s.position={0,0,0,1};s.right={1,0,0,0};s.front={0,-1,0,0};s.up={0,0,1,0};
    s.far_metres=100;s.captured_unix_ms=1000;s.ratio={100.f/99.9f,-.1f/99.9f,0,0};
    s.viewport={0,0,1707,960,0,1};
    s.projection={1/tx,0,0,0,0,1/ty,0,0,0,0,-100.f/99.9f,-10.f/99.9f,0,0,-1,0};
    e.f("McWarpSourceTanHalf",{tx,ty});
    const auto draw=[&](bool resolve){
        s.resolved_centre.reset();
        if(resolve)s.resolved_centre=std::array<float,2>{0,0};
        const auto t=minecome::world_reprojection::make(s,v,1280,720,1000,1100);
        check(t&&t->paired_lens==resolve,"paired or baseline reprojection admitted as requested");
        e.rotation(t->rotation_only);
        if(!t->rotation_only)e.compact_pass();
        e.set("McWarpTargetOrigin",t->target_position.data(),12);
        e.set("McWarpClipX",t->clip[0].data(),16);e.set("McWarpClipY",t->clip[1].data(),16);
        e.set("McWarpDepthOffset",t->depth_uv.data(),8);
        return e.render();
    };
    for(bool translate:{false,true}){
        s.position[0]=translate?.018f:0.f;
        s.projection[2]=s.projection[6]=0;
        const auto base=draw(true);
        const auto visible=base.size()-count(base,background);
        check(visible>80&&visible<25000,"a single nonempty nearby arrow");
        std::size_t old_max=0,now_max=0;
        for(const float dx:{-.46f,.46f})for(const float dy:{-.48f,.48f}){
            s.projection[2]=-2*dx/s.viewport.width;
            s.projection[6]=2*dy/s.viewport.height;
            const auto changed=[&](const std::vector<pixel> &out){
                std::size_t n=0;
                for(std::size_t i=0;i<out.size();++i)if(!same(base[i],out[i]))++n;
                return n;
            };
            old_max=std::max(old_max,changed(draw(false)));
            now_max=std::max(now_max,changed(draw(true)));
        }
        check(old_max>0 && !now_max,"reproduce raster shake and suppress it in all resolved frames");
        std::cout<<"REST_ARROW_PASS translated="<<translate<<" visible="<<visible<<" raster_changed_max="
                 <<old_max<<" resolved_changed_max="<<now_max<<" width="<<w<<" height="<<h<<"\n";
    }
}

// Reproject the same real Minecraft scene twice. The only world change is a
// stale or live crosshair. The HUD plane is omitted to isolate the wireframe.
void replay_outline(effect &e,const std::filesystem::path &stale,const std::filesystem::path &hover,float fov){
    using namespace minecome::host_depth;
    check(std::isfinite(fov)&&fov>.05f&&fov<3.f,"bounded guest field of view");
    const auto n=e.width*e.height;
    const auto off=read_world_layers(e,stale),on=read_world_layers(e,hover);
    const float ty=std::tan(fov*.5f),tx=ty*e.width/e.height;
    const auto metres=[](std::uint32_t bits){
        float d;std::memcpy(&d,&bits,sizeof(d));
        return d>0.f&&d<1.f?.05f*512.f/(512.f-d*(512.f-.05f)):0.f;
    };
    const auto light=[](std::uint32_t rgba){
        return int((54*(rgba&255)+183*((rgba>>8)&255)+19*((rgba>>16)&255)+128)>>8);
    };
    struct stroke {vec3 point;bool bright;};
    std::vector<stroke> strokes;
    // Find high-contrast changes over the existing solid block, never the
    // silhouette against transparent sky or an unrelated change in depth.
    for(unsigned i=0;i<n;++i){
        const auto a=off[n+i],b=on[n+i];
        if((a>>24)<240||(b>>24)<192||a==b)continue;
        const float d=metres(on[2*n+i]),before=metres(off[2*n+i]);
        if(d<.6f||d>6.f||std::abs(d-before)>.03f)continue;
        const int old=light(a),now=light(b);
        if(!(now<=72&&old-now>=20)&&!(now>=160&&now-old>=40))continue;
        const float x=2*((i%e.width+.5f)/e.width)-1,y=1-2*((i/e.width+.5f)/e.height);
        strokes.push_back({{x*d*tx,d,y*d*ty},now>=160});
    }
    const auto white=std::count_if(strokes.begin(),strokes.end(),[](const stroke &s){return s.bright;});
    std::cout<<"OUTLINE_SOURCE dark="<<strokes.size()-white<<" bright="<<white<<'\n';
    check(white>=40&&strokes.size()-white>=40,"both wireframe strokes present");
    const auto run=[&](float yaw,float pitch,float slide){
        const float sy=std::sin(yaw),cy=std::cos(yaw),sp=std::sin(pitch),cp=std::cos(pitch);
        const vec3 right{cy,-sy,0},forward{sy*cp,cy*cp,sp},up{-sy*sp,-cy*sp,cp};
        e.defaults();
        e.f("McWarpSourceTanHalf",{tx,ty});
        e.f("McWarpClipX",{1/tx,0,0,0});e.f("McWarpClipY",{0,1/ty,0,0});
        e.set("McWarpTargetRight",right.data(),12);e.set("McWarpTargetForward",forward.data(),12);
        e.set("McWarpTargetUp",up.data(),12);e.f("McWarpTargetOrigin",{slide,0,0});
        const auto draw=[&](const auto &frame){
            e.atlas=frame;e.compact=false;e.rotation(slide==0);
            if(slide!=0&&e.bounds().compact())e.compact_pass();
            return e.render();
        };
        std::fill(e.host_depth.begin(),e.host_depth.end(),1.f);
        const auto before=draw(off),after=draw(on);
        const int w=int(e.output_width),h=int(e.output_height);
        unsigned total[2]{},match[2]{};
        for(auto edge:strokes){
            edge.point[0]-=slide;
            const float z=dot(edge.point,forward);
            if(z<=0)continue;
            const int x=int((.5f+.5f*dot(edge.point,right)/(tx*z))*w);
            const int y=int((.5f-.5f*dot(edge.point,up)/(ty*z))*h);
            if(x<1||y<1||x>=w-1||y>=h-1)continue;
            ++total[edge.bright];bool found=false;
            // At most one output pixel of rasterisation error is allowed.
            for(int v=y-1;v<=y+1&&!found;++v)for(int u=x-1;u<=x+1;++u){
                const auto a=before[v*w+u],b=after[v*w+u];
                const float delta=(54*(b.r-a.r)+183*(b.g-a.g)+19*(b.b-a.b))/256;
                if(edge.bright?delta>.14f:delta<-.06f){found=true;break;}
            }
            if(found)++match[edge.bright];
        }
        std::fill(e.host_depth.begin(),e.host_depth.end(),100.f/99.9f-10.f/99.9f/.5f);
        const auto hidden=draw(on);
        const auto leaks=std::count_if(hidden.begin(),hidden.end(),[](pixel p){return !same(p,background);});
        std::cout<<"OUTLINE_TARGET yaw="<<yaw<<" pitch="<<pitch<<" slide="<<slide
                 <<" dark="<<match[0]<<'/'<<total[0]<<" bright="<<match[1]<<'/'<<total[1]<<" leaks="<<leaks<<'\n';
        for(int tone:{0,1})check(total[tone]>=40&&match[tone]*10>=total[tone]*9,"projected outline matches the visible block");
        check(leaks==0,"no wireframe or block behind nearer scenery");
    };
    run(0,0,0);run(.3f,.12f,0);run(-.3f,-.12f,0);
    run(.24f,-.1f,.075f);run(-.24f,.1f,-.075f);
    std::cout<<"OUTLINE_REPLAY_PASS views=5 width="<<e.output_width<<" height="<<e.output_height<<'\n';
}

void gpu_cases(effect &e){
 const unsigned w=e.width;const float shift=40*e.tanx/w;
 e.clear();e.patch(32,18,4,4,10,red8);const auto identity=e.render();check(count(identity,red)==16,"identity preserves all16 source pixels");hud(identity,w);const float baseline=centroid(identity,w,red);
 for(const char *flag:{"McWorldWarpReady","McHostDepthReady","McHostDepthAvailable"}){
  e.b(flag,false);const auto missing=e.render();check(count(missing,red)==0,"missing registration never displays screen-fixed world pixels");hud(missing,w);e.b(flag,true);
 }
 for(int degrees=-45;degrees<=45;degrees+=5){
  const float yaw=degrees*float(std::acos(-1.))/180;
  e.f("McWarpTargetForward",{std::sin(yaw),std::cos(yaw),0});e.f("McWarpTargetRight",{std::cos(yaw),-std::sin(yaw),0});
  const auto turned=e.render();
  const double predicted=.5*w-.5+(.5*w/e.tanx)*std::tan(std::atan(4.*e.tanx/w)-yaw);
  check(std::abs(centroid(turned,w,red)-predicted)<1.0,"continuous pan follows a fixed world bearing within a pixel");hud(turned,w);
 }
 e.defaults();
 e.f("McWarpTargetOrigin",{shift,0,0});const auto translated=e.render();check(count(translated,red)==16&&std::abs(centroid(translated,w,red)-(baseline-2))<.1f,"translation shifts real source depth by two pixels");hud(translated,w);check(same(translated[19*w+35],background),"disocclusion leaves former source location empty");
 e.defaults();const float angle=10.f*float(std::acos(-1.))/180;e.f("McWarpTargetForward",{std::sin(angle),std::cos(angle),0});e.f("McWarpTargetRight",{std::cos(angle),-std::sin(angle),0});const auto rotated=e.render();const float delta=baseline-centroid(rotated,w,red);check(delta>2&&delta<4.5f,"rotation changes reconstructed world position in the correct direction");hud(rotated,w);
 e.defaults();e.f("McWarpClipX",{1/e.tanx,0,2.f/w,0});const auto jitter=e.render();check(std::abs(centroid(jitter,w,red)-baseline-1)<.1f,"unpaired raster lens preserves a real off-axis shift");hud(jitter,w);
 // A one-pixel foreground blocker in the raster view must hit the
 // corresponding resolved ray. Use both signs and both geometry paths.
 for(bool rotation:{false,true})for(int dx:{-1,1})for(int dy:{-1,1}){
  e.clear();e.rotation(rotation);e.patch(30,16,5,5,4,red8);
  e.f("McWarpDepthOffset",{float(dx)/w,float(dy)/e.height});
  e.host_depth[(18+dy)*w+(32+dx)]=100.f/99.9f-.1f/99.9f*100/2;
  const auto pixels=e.render();
  check(count(pixels,red)==24&&same(pixels[18*w+32],background)&&same(pixels[(18+dy)*w+32+dx],red),
        "raster occlusion follows the signed depth offset while colour stays fixed");
  hud(pixels,w);
 }
 e.clear();e.patch(32,18,4,4,10,red8);
 e.defaults();const float raw5=100.f/99.9f+(-.1f/99.9f)*100/5;std::fill(e.host_depth.begin(),e.host_depth.end(),raw5);auto occluded=e.render();check(count(occluded,red)==0,"current native foreground depth occludes reprojected geometry");hud(occluded,w);
 e.clear();e.patch(26,18,2,4,10,red8);e.patch(28,18,2,4,5,blue8);e.f("McWarpTargetOrigin",{shift,0,0});auto overlap=e.render();check(count(overlap,red)==0&&count(overlap,blue)==8,"reciprocal MAX resolves nearer overlapping surface");const auto reverse=e.render(true);check(overlap.size()==reverse.size()&&std::equal(overlap.begin(),overlap.end(),reverse.begin(),[](pixel a,pixel b){return same(a,b);}),"overlap resolution is independent of source draw order");hud(overlap,w);
 e.clear();e.patch(32,18,2,4,5,red8);e.patch(34,18,2,4,10,blue8);e.f("McWarpTargetOrigin",{shift,0,0});auto discontinuity=e.render();check(count(discontinuity,red)==8&&count(discontinuity,blue)==8,"separate depth surfaces retain independent pixel quads");for(unsigned y=18;y<22;++y)for(unsigned x=30;x<32;++x)check(same(discontinuity[y*w+x],background),"depth discontinuity has no connecting triangles or hole fill");hud(discontinuity,w);
 e.clear();e.patch(32,18,2,2,10,red8);for(unsigned y=18;y<20;++y)for(unsigned x=32;x<34;++x)e.atlas[(e.height*2+y)*w+x]=0x3f800000u;e.patch(36,18,2,2,5,0x000000ff);auto invalid=e.render();check(count(invalid,red)==0&&count(invalid,blue)==0,"sky and zero-alpha cells generate no world fragments");hud(invalid,w);
 e.clear();e.patch(32,18,4,4,10,red8);e.f("McWarpTargetOrigin",{0,20,0});auto behind=e.render();check(count(behind,red)==0,"entire pixel behind target eye is rejected");hud(behind,w);
}
void walking_plane(effect &e){
 // Inverse depth varies linearly across this sloping wall. A sideways
 // step opens cracks if neighbouring texels project at unrelated depths.
 e.clear();
 constexpr double slope=.0008,base=.33;
 for(unsigned x=480;x<800;++x)
  e.patch(x,280,1,160,float(1/(base-slope*(x+.5-640))),x%2?red8:blue8);
 unsigned samples=0,holes=0,blended=0,mismatch=0;
 for(float shift:{.08f,.12f,-.12f}){
  e.f("McWarpTargetOrigin",{shift,0,0});
  const auto image=e.render();
  check_compact(e,image);
  for(unsigned x=520;x<760;++x){
   // Analytic inverse of the translated horizontal projection. Ignore
   // subpixel ties for stripe phase only. Count every hole or soft pixel.
   const auto source=640+(x+.5-640+shift*360*base)/(1+shift*360*slope);
   const pixel expected=int(source)%2?red:blue;
   for(unsigned y=290;y<430;++y){
    const auto p=image[y*e.width+x];++samples;
    if(same(p,background))++holes;
    else if(!same(p,red)&&!same(p,blue))++blended;
    else if(std::abs(source-std::round(source))>.01&&!same(p,expected))++mismatch;
   }
  }
 }
 std::cout<<"WALKING_PLANE samples="<<samples<<" holes="<<holes<<" blended="<<blended<<" wrong_stripe="<<mismatch<<"\n";
 check(!holes&&!blended&&!mismatch,"translated tilted single-pixel stripes stay opaque, sharp and anchored");
 // This 8 cm step fits the grazing-angle limit, but the opposite texel
 // belongs to a flat surface. The eye translation reveals a two-pixel gap.
 e.clear();
 e.patch(480,280,160,160,2.f,red8);
 e.patch(640,280,160,160,2.08f,blue8);
 e.f("McWarpTargetOrigin",{.25f,0,0});
 const auto step=e.render();
 check_compact(e,step);
 for(unsigned y=290;y<430;++y){
  const auto *row=step.data()+y*e.width;
  check(same(row[594],red)&&same(row[595],background)&&same(row[596],background)&&same(row[597],blue),
        "a depth discontinuity must not be connected as a steep plane");
 }
}
void bounds_cases(effect &e){
 e.clear();check(e.bounds().count()==0,"empty world with opaque HUD and clear depth");
 check(e.bounds().row_batch()==0,"empty world uses no row batch");
 e.patch(1279,559,1,1,4,0x01000000u);e.patch(0,560,1,1,4,0x01000000u);
 auto area=e.bounds();
 check(area.compact()&&area.count()==128&&area.top[0]==560*1280-64&&area.bottom[0]==560*1280,"alpha edges across row split");
 e.clear();e.patch(0,0,1280,180,4,red8);check(e.bounds().compact()&&e.bounds().row_batch()==0,"quarter grid exactly fits and keeps compact priority");
 e.patch(1279,719,1,1,3,red8);check(!e.bounds().compact(),"last texel forces dense path");
 check(e.bounds().row_batch()==1,"quarter plus one isolated final texel uses half rows");
 e.clear();e.patch(22,2,140,75,4,red8);e.patch(510,519,70,62,3,blue8);
 check(!e.bounds().compact(),"sparse but widely separated needs full path");
 e.clear();e.patch(22,455,140,75,4,red8);e.patch(510,519,70,62,3,blue8);
 e.f("McWarpTargetOrigin",{.18f,-.25f,.06f});check_compact(e,e.render());
 unsigned row_checks[2]{};
 for(int mode:{1,2}){
  const unsigned rows=mode==1?360:504,upper=rows-160;
  // Nonzero X on both ranges and a large gap before the bottom band.
  // The very last pixel has a distinct colour and survives translation.
  e.clear();e.patch(112,32,960,upper,5,red8);e.patch(448,560,832,160,7,blue8);
  e.patch(1279,719,1,1,7,green8);
  const auto area=e.bounds(),expanded=area.row_bounds();
  check(area.row_batch()==mode&&expanded.count()==int(rows*1280)&&
        expanded.top==minecome::hud::WorldBounds::Rect{32*1280,1280,int(upper*1280)}&&
        expanded.bottom==minecome::hud::WorldBounds::Rect{560*1280,1280,160*1280},"expand partial columns and retain row boundaries");
  e.f("McWarpTargetOrigin",{0,-.005f,0});
  const auto full=e.render();
  check(same(full.back(),green),"translated reference includes the last pixel");
  check_rows(e,full,row_checks);
  e.patch(123,31,1,1,5,red8);
  check(e.bounds().row_batch()==(mode==1?2:0),"one extra row promotes to the next safe capacity");
 }
 check(row_checks[0]==1&&row_checks[1]==2,"both row capacities exercised against full rasterization");
 std::cout<<"ROW_BATCH_PASS identical_half_views="<<row_checks[0]<<" identical_wide_views="<<row_checks[1]<<" last_pixel=true thresholds=true\n";
}
// A/B at the actual 2560x1440 Play target, using the same 1280x720 atlas,
// camera, draw budget and hardware. Include geometry, blending and final HUD.
// Neither CPU transfers nor display scanout are part of the timing interval.
void hardware_compare(const std::filesystem::path &path,const std::filesystem::path &prior,const std::filesystem::path &frame){
 effect a(prior,1280,720,true,D3D_DRIVER_TYPE_HARDWARE,true,2);
 effect b(path,1280,720,true,D3D_DRIVER_TYPE_HARDWARE,false,2);
 const auto scene=load_atlas(a,frame);
 load_atlas(b,frame);
 check(scene.adaptive,"recorded adaptive image");
 const auto area=a.bounds();
 for(auto *e:{&a,&b}){
  if(area.compact())e->compact_pass();
  else if(area.row_batch())e->row_pass(area.row_batch());
  const auto &f=scene.forward;
  // The pre-sweep frame faces away from both walls. Exercise its rear panel.
  const float yaw=std::atan2(f[0],f[1])+.14f+(f[1]>0?3.14159265f:0.f);
  const float s=std::sin(yaw),c=std::cos(yaw);
  const float h=std::hypot(f[0],f[1]);
  e->f("McWarpTargetRight",{c,-s,0});
  e->f("McWarpTargetForward",{s*h,c*h,f[2]});
  e->f("McWarpTargetUp",{-s*f[2],-c*f[2],h});
  e->f("McWarpTargetOrigin",{-.086f,.047f,.02f});
  e->f("McWarpClipX",{1/scene.tx,0,.00037f,0});
  e->f("McWarpClipY",{0,1/scene.ty,-.00083f,0});
 }
 const auto before=a.render(),after=b.render();
 compare_nearest(b,a);
 check(before.size()==2560*1440&&before.size()==after.size(),"same full-resolution images");
 unsigned drawn=0,different=0,lost=0,gained=0;
 for(unsigned i=0;i<before.size();++i){
  const bool was=!same(before[i],background),now=!same(after[i],background);
  drawn+=was;lost+=was&&!now;gained+=now&&!was;
  different+=std::memcmp(&before[i],&after[i],sizeof(pixel))!=0;
 }
 std::array<double,21> old_ms{},new_ms{};
 for(int i=-4;i<21;++i){
  double left{},right{};
  auto draw=[](effect &e,double &ms){e.render(false,&ms,false);};
  if(i%2){draw(a,left);draw(b,right);}else{draw(b,right);draw(a,left);}
  if(i>=0){old_ms[i]=left;new_ms[i]=right;}
 }
 std::sort(old_ms.begin(),old_ms.end());std::sort(new_ms.begin(),new_ms.end());
 std::cout<<"HARDWARE_COMPARE pixels="<<before.size()<<" visible="<<drawn<<" different="<<different
          <<" lost="<<lost<<" gained="<<gained<<" median_ms="<<old_ms[10]<<"/"<<new_ms[10]
          <<" p95_ms="<<old_ms[19]<<"/"<<new_ms[19]<<" pairs=21 exact_depth_pixels="<<before.size()<<"\n";
 check(drawn>10000,"comparison must contain visible blocks");
 check(!lost&&!gained,"both shader versions cover the same pixels");
}

// The former presentation check used a different time source immediately
// after capturing a native sample. Keep this a diagnostic since OS timer
// granularity varies. Never require an inversion on a particular machine.
void clock_compare(){
 unsigned mixed=0,consistent=0;std::uint64_t largest=0;
 for(unsigned i=0;i<100000;++i){
  const auto captured=minecome::host_depth::unix_milliseconds();
  FILETIME time{};GetSystemTimeAsFileTime(&time);
  const auto ticks=(std::uint64_t(time.dwHighDateTime)<<32)|time.dwLowDateTime;
  const auto coarse=(ticks-116444736000000000ULL)/10000;
  if(coarse<captured){++mixed;if(captured-coarse>largest)largest=captured-coarse;}
  consistent+=minecome::host_depth::unix_milliseconds()<captured;
 }
 std::cout<<"DEPTH_CLOCK samples=100000 mixed_future="<<mixed<<" max_ms="<<largest<<" same_future="<<consistent<<"\n";
}
void hardware_benchmark(const std::filesystem::path &path){
 ComPtr<ID3D11Device> probe;const D3D_FEATURE_LEVEL requested=D3D_FEATURE_LEVEL_11_0;D3D_FEATURE_LEVEL obtained{};
 if(FAILED(D3D11CreateDevice(nullptr,D3D_DRIVER_TYPE_HARDWARE,nullptr,0,&requested,1,D3D11_SDK_VERSION,&probe,&obtained,nullptr))){std::cout<<"WORLD_REPROJECTION_HARDWARE_SKIP no_d3d11_hardware_device=true\n";return;}
 ComPtr<IDXGIDevice> dxgi;hr(probe.As(&dxgi),"DXGI device");ComPtr<IDXGIAdapter> adapter;hr(dxgi->GetAdapter(&adapter),"hardware adapter");DXGI_ADAPTER_DESC description{};hr(adapter->GetDesc(&description),"hardware description");probe.Reset();
 effect gpu(path,1280,720,true,D3D_DRIVER_TYPE_HARDWARE);
 for(unsigned rows:{320u,460u}){
  gpu.clear();gpu.patch(96,24,1024,rows-160,5,red8);gpu.patch(320,560,960,160,7,blue8);
  gpu.f("McWarpTargetOrigin",{.1f,-.04f,.02f});
  const int mode=gpu.bounds().row_batch();
  check(mode==(rows==320?1:2),"hardware scene selects intended row capacity");
  auto median=[&]{
   double elapsed{};for(unsigned i=0;i<3;++i)gpu.render(false,&elapsed,false);
   std::array<double,5> samples{};
   for(auto &value:samples)gpu.render(false,&value,false);
   std::sort(samples.begin(),samples.end());return samples[2];
  };
  const auto full=gpu.render();const auto full_ms=median();
  gpu.row_pass(mode);const auto reduced=gpu.render();
  check(!std::memcmp(full.data(),reduced.data(),full.size()*sizeof(pixel))&&count(full,red)>100000&&count(full,blue)>100000,
        "hardware row timing compares identical visible scenes");
  const auto row_ms=median();
  std::cout<<"ROW_BATCH_HARDWARE_TIMING rows="<<rows<<" mode="<<mode<<" full_median_ms="<<full_ms<<" row_median_ms="<<row_ms<<" measured_frames=5 warmup_frames=3\n";
 }
 for(const bool rotation:{false,true})for(const bool filled:{false,true})for(const bool compact:{false,true}){
  if(compact&&(rotation||filled))continue;
  gpu.clear();if(filled)gpu.patch(0,0,1280,720,10,red8);else gpu.patch(512,90,256,540,10,red8);
  gpu.rotation(rotation);
  if(compact)gpu.compact_pass();
  const auto visible=gpu.render();check(count(visible,red)==(filled?1280u*720u-8u:256u*540u),"hardware timing scene really rasterizes the stated occupied area");hud(visible,1280);
  // Three warmups and five GPU timestamps, all exact production-grid draws.
  // Resource upload/readback and shader compilation are outside this interval.
  double elapsed{};for(unsigned i=0;i<3;++i)gpu.render(false,&elapsed,false);
  std::vector<double> samples;for(unsigned i=0;i<5;++i){gpu.render(false,&elapsed,false);samples.push_back(elapsed);}std::sort(samples.begin(),samples.end());
  std::cout<<"WORLD_REPROJECTION_HARDWARE_TIMING occupied_percent="<<(filled?100:15)<<" gpu_median_ms="<<samples[2]<<" gpu_peak_ms="<<samples.back()<<" measured_frames=5 warmup_frames=3 geometry_passes="<<(rotation?0:1)<<" compact="<<compact<<" composition_passes=1 adapter_vendor="<<description.VendorId<<" adapter_device="<<description.DeviceId<<"\n";
 }
}
}
int wmain(int argc,wchar_t **argv){try{
 if(argc==2&&std::wstring(argv[1])==L"--clock-timing"){clock_compare();return 0;}
 if(argc==6&&std::wstring_view(argv[2])==L"--outline"){
  const auto fx=std::filesystem::absolute(argv[1]);
  check(std::filesystem::is_regular_file(fx)&&std::filesystem::file_size(fx)<1024*1024,"bounded actual shader source");
  effect e(fx,1280,720,true,D3D_DRIVER_TYPE_WARP,false,2);
  replay_outline(e,argv[3],argv[4],std::stof(argv[5]));return 0;
 }
 if(argc==5&&std::wstring_view(argv[2])==L"--resting-arrow"){
  const auto fx=std::filesystem::absolute(argv[1]);
  check(std::filesystem::is_regular_file(fx)&&std::filesystem::file_size(fx)<1024*1024,"bounded arrow shader source");
  effect e(fx,1280,720,true,D3D_DRIVER_TYPE_WARP,false,2);
  resting_arrow(e,argv[3],std::stof(argv[4]));return 0;
 }
 if(argc==5&&std::wstring(argv[2])==L"--hardware-compare"){
  hardware_compare(std::filesystem::absolute(argv[1]),std::filesystem::absolute(argv[3]),argv[4]);return 0;
 }
 check(argc==2||argc==6||(argc==13&&std::wstring(argv[3])==L"--pillars")||(argc==7&&std::wstring_view(argv[3])==L"--capacity")||((argc==7||argc==8)&&std::wstring(argv[3])==L"--courtyard"),"usage: minecome_world_reprojection_tests <actual MineComeWorldHud.fx> [turn-before.bin <centreX centreY centreZ | --pillars x1 y1 z1 x2 y2 z2 x3 y3 z3 | --courtyard hostX hostY hostZ [prior.fx] | --capacity hostX hostY hostZ>]");const auto path=std::filesystem::absolute(argv[1]);check(std::filesystem::is_regular_file(path)&&std::filesystem::file_size(path)<1024*1024,"bounded actual shader source");cpu_guards();
 const auto began=std::chrono::steady_clock::now();effect synthetic(path,64,36,false);gpu_cases(synthetic);const auto correctness_ms=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-began).count();
 effect production(path,1280,720,true);production.clear();production.patch(640,360,4,4,10,red8);const auto full_at=std::chrono::steady_clock::now();const auto smoke=production.render();const auto full_ms=std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now()-full_at).count();check(count(smoke,red)==16,"default1280x720 full-grid production smoke");hud(smoke,1280);
 std::cout<<"WORLD_REPROJECTION_GPU_PASS checks="<<checks<<" synthetic_resolution=64x36 production_resolution=1280x720 production_vertices_per_geometry_pass=5529600 correctness_ms="<<correctness_ms<<" production_full_grid_ms="<<full_ms<<" adapter=WARP actual_fx_bytecode=true live_game_verified=false\n";
 play_turn(production);surround_turn(production,false);surround_turn(production,true);bounds_cases(production);
 separated_builds(production);walking_plane(production);
 auto centre=[&](int i){return minecome::host_depth::vec3{std::stof(argv[i]),std::stof(argv[i+1]),std::stof(argv[i+2])};};
 if(argc==6)replay_builds<1>(production,argv[2],{centre(3)});
 if(argc==7||argc==8){
  std::unique_ptr<effect> prior;
  if(argc==8)prior=std::make_unique<effect>(argv[7],1280,720,true,D3D_DRIVER_TYPE_WARP,true);
  replay_courtyard(production,argv[2],centre(4),prior.get(),std::wstring_view(argv[3])==L"--capacity");
 }
 if(argc==13)replay_builds<3>(production,argv[2],{centre(4),centre(7),centre(10)});
 hardware_benchmark(path);return 0;
 }catch(const std::exception &e){std::cerr<<"WORLD_REPROJECTION_GPU_FAIL "<<e.what()<<'\n';return 1;}}
