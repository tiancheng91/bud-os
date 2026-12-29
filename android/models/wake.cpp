// BudOS, mono 16 kHz. One state owned by the recorder thread.
#include <algorithm>
#include <cstdio>
#include <cmath>
#include <cstring>
#include <cstdint>
#include <memory>
#include <vector>
extern "C" const float cweights[];
using namespace std;
struct Detector {
 virtual ~Detector()=default;
 virtual float step(const int16_t* audio)=0;
 float hist[4]={};
 int pos=0;
 float accept(const int16_t* audio){
  hist[pos++ & 3]=step(audio);
  return (hist[0]+hist[1]+hist[2]+hist[3])*.25f;
 }
};
struct Mandarin:Detector {
 float hann[400],mel[257],ct[256],st[256],raw[560]={},ctx[5][80]={},mem[4][12][128]={};
 float paths[7],recent[3]={};
 int ages[7]={},frames=0,n=0,tick=0;
 Mandarin(){
  for(int i=0;i<400;i++)hann[i]=pow(.5-.5*cos(6.283185307179586*i/399),.85);
  for(int i=0;i<256;i++){
   ct[i]=cos(6.283185307179586*i/512);st[i]=-sin(6.283185307179586*i/512);
   mel[i]=81*log((700+16000.*i/512)/720)/log(8700./720);
  }
  fill_n(paths,7,-1e5f);
 }
 void spectrum(float*out){
  float r[512]={},im[512]={},avg=0;
  for(int i=0;i<400;i++)avg+=raw[i];
  avg/=400;
  for(int i=0;i<400;i++)r[i]=((raw[i]-avg)-.97f*(raw[max(i-1,0)]-avg))*hann[i];
  for(int i=1,j=0;i<512;i++){
   int b=256;while(j&b){j^=b;b>>=1;}j^=b;if(i<j)swap(r[i],r[j]);
  }
  for(int k=1;k<512;k*=2)for(int a=0;a<512;a+=k*2)for(int j=0;j<k;j++){
   int i=a+j,h=i+k,b=j*256/k;
   float u=r[h]*ct[b]-im[h]*st[b],v=r[h]*st[b]+im[h]*ct[b];
   r[h]=r[i]-u;im[h]=im[i]-v;r[i]+=u;im[i]+=v;
  }
  fill_n(out,80,0.f);
  for(int i=1;i<256;i++){
   float p=r[i]*r[i]+im[i]*im[i];int b=int(mel[i]);float f=mel[i]-b;
   if(b>0)out[b-1]+=p*(1-f);
   if(b<80)out[b]+=p*f;
  }
  for(int i=0;i<80;i++)out[i]=logf(max(out[i],1.1920929e-7f));
 }
 static void fc(const float*&w,const float*x,int n,float*y,int m,bool bias=true,bool relu=false){
  for(int j=0;j<m;j++,w+=n){
   float a=0,b=0,c=0,d=0;
   for(int i=0;i<n;i+=4){a+=w[i]*x[i];b+=w[i+1]*x[i+1];c+=w[i+2]*x[i+2];d+=w[i+3]*x[i+3];}
   y[j]=(a+b)+(c+d);
  }
  if(bias)for(int j=0;j<m;j++){y[j]+=*w++;if(relu)y[j]=max(y[j],0.f);}
 }
 void infer(){
  const float*w=cweights;
  float x[400],y[250],z[140],h[128],logits[127];
  for(int i=0;i<400;i++)x[i]=(ctx[i/80][i%80]-w[i])*w[i+400];
  w+=800;
  fc(w,x,400,z,140);fc(w,z,140,y,250,true,true);
  for(auto &a:mem){
   memmove(a,a+1,11*sizeof(a[0]));
   // The two 250-wide projections require a scalar tail.
   for(int j=0;j<128;j++){
    float s=0;for(int k=0;k<250;k++)s+=y[k]**w++;
    a[11][j]=s;
   }
   for(int j=0;j<128;j++){
    float s=a[9][j];
    for(int k=0;k<10;k++)s+=a[k][j]*w[k*128+j];
    h[j]=s+a[10][j]*w[1280+j]+a[11][j]*w[1408+j];
   }
   w+=1536;
   fc(w,h,128,y,250,true,true);
  }
  for(int j=0;j<140;j++){float s=0;for(int k=0;k<250;k++)s+=y[k]**w++;z[j]=s;}
  for(float &a:z)a+=*w++;
  fc(w,z,140,logits,127);
  float peak=*max_element(logits,logits+127),sum=0;
  for(auto &a:logits){a=expf(a-peak);sum+=a;}
  auto lp=[&](initializer_list<int> ids){float p=0;for(int i:ids)p+=logits[i];return logf(max(p/sum,1e-20f));};
  float b=lp({0}),ya=lp({34});
  float v[]={lp({16}),b,lp({53}),b,ya,b,ya};
  for(int i=6;i>=0;i--){
   int j=i;
   if(i && paths[i-1]>paths[j])j=i-1;
   if((i==2||i==4)&&paths[i-2]>paths[j])j=i-2;
   ages[i]=i?ages[j]+1:0;
   paths[i]=ages[i]>63?-1e5f:v[i]+(i?paths[j]:0.f);
  }
  recent[tick++%3]=expf(paths[6]*.25f);
 }
 float step(const int16_t*s) override{
  for(int k=0;k<320;k++){
   raw[n++]=s[k];
   if(n==400){
    memmove(ctx,ctx+1,4*sizeof(ctx[0]));
    spectrum(ctx[4]);
    if(!frames)for(int j=0;j<4;j++)copy_n(ctx[4],80,ctx[j]);
    if(frames%3==2)infer();
    ++frames;
    memmove(raw,raw+160,240*sizeof(float));n=240;
   }
  }
  return *max_element(recent,recent+3);
 }
};
#include <time.h>
double cpu(){timespec t;clock_gettime(CLOCK_THREAD_CPUTIME_ID,&t);return t.tv_sec+1e-9*t.tv_nsec;}
#ifdef HOST_TEST
int main(int argc,char**argv){
 if(argc==2){
   vector<int16_t> a(320*6000);
   if(fread(a.data(),2,a.size(),stdin)!=a.size())return 1;
   for(int i=0;i<4;i++){ Mandarin m;double sum=0;double st=cpu();for(int j=0;j<6000;j++)sum+=m.accept(a.data()+320*j);
     printf("FunASR %.6f %.6f\n",(cpu()-st)*1000/120,sum);}
   return 0;
 }
 unsigned char b[4];int16_t x[320];
 while(fread(b,1,4,stdin)==4){
  unique_ptr<Detector>d(new Mandarin);
  int n=b[0]*16777216+b[1]*65536+b[2]*256+b[3];
  for(int i=0;i<n;i++){
   if(fread(x,2,320,stdin)!=320)return 1;
   for(auto &a:x)a=__builtin_bswap16(a);
   float p=d->accept(x);
   fwrite(&p,4,1,stdout);
  }
 }
}
#else
#include <jni.h>
extern "C" JNIEXPORT jlong JNICALL Java_net_appsvc_bud_voice_NativeWake_create(JNIEnv*,jobject){
 return reinterpret_cast<jlong>(new Mandarin);
}
extern "C" JNIEXPORT void JNICALL Java_net_appsvc_bud_voice_NativeWake_release(JNIEnv*,jobject,jlong ptr){
 delete reinterpret_cast<Detector*>(ptr);
}
extern "C" JNIEXPORT jfloat JNICALL Java_net_appsvc_bud_voice_NativeWake_score(JNIEnv*env,jobject,jlong ptr,jshortArray pcm){
 if(!ptr||env->GetArrayLength(pcm)!=320)return 0;
 jshort frame[320];env->GetShortArrayRegion(pcm,0,320,frame);
 return reinterpret_cast<Detector*>(ptr)->accept(frame);
}
#endif
