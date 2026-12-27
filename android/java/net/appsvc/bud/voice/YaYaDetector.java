package net.appsvc.bud.voice;

import java.io.*;
import java.util.Arrays;

/** YaYa v1, 16 kHz PCM. Causal inference. No heap allocations on a normal frame. */
public final class YaYaDetector {
    private static final int M=32, N=512;
    private final double[] hann=new double[N], cs=new double[256], sn=new double[256], real=new double[N], imag=new double[N];
    private final int[] reverse=new int[N];
    private final float[] carry=new float[192], mel=new float[M], average=new float[4], head=new float[M];
    private final float[][] bank=new float[122][M];
    private final int[] low=new int[122], high=new int[122];
    private final Layer[] layers=new Layer[6];
    private final float bias;
    private int offset=0;
    private static final class Layer {
        final float[] weights=new float[M*M*5], bias=new float[M], out=new float[M];
        final float[][] frames;
        final int dilation;
        int next=0;
        Layer(DataInputStream input,int d) throws IOException {
            dilation=d; frames=new float[d*4+1][M];
            load(input,weights); load(input,bias);
        }
        void reset() { next=0; for(float[] f:frames) Arrays.fill(f,0f); }
        float[] apply(float[] x) {
            System.arraycopy(x,0,frames[next],0,M);
            if (++next==frames.length) next=0;
            System.arraycopy(bias,0,out,0,M);
            int weight=0,index=next;
            for(int tap=0;tap<5;tap++){
                float[] v=frames[index];
                for(int ch=0;ch<M;ch++){
                    float sum=out[ch];
                    for(int j=0;j<M;j++) sum+=weights[weight++]*v[j];
                    out[ch]=sum;
                }
                index+=dilation;
                if(index>=frames.length) index-=frames.length;
            }
            for(int i=0;i<M;i++) if(out[i]<0) out[i]=0;
            return out;
        }
    }
    private static void load(DataInputStream in,float[] data) throws IOException {
        for(int i=0;i<data.length;i++) data[i]=in.readFloat();
    }
    public YaYaDetector(InputStream stream) throws IOException {
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(stream))){
            if(in.readInt()!=0x59415931) throw new IOException("YAY1");
            int[] rates={1,1,2,4,6,8};
            for(int i=0;i<6;i++) layers[i]=new Layer(in,rates[i]);
            load(in,head); bias=in.readFloat();
            if(in.read()!=-1) throw new IOException("model length");
        }
        for(int i=0;i<N;i++){
            hann[i]=.5-.5*Math.cos(2*Math.PI*i/(N-1));
            reverse[i]=Integer.reverse(i)>>>23;
            if(i<N/2){ cs[i]=Math.cos(-2*Math.PI*i/N); sn[i]=Math.sin(-2*Math.PI*i/N); }
        }
        double[] edge=new double[34];
        for(int j=0;j<34;j++) edge[j]=775*Math.pow(4480./775,j/33.)-700;
        for(int i=0;i<bank.length;i++){
            double f=i*16000./N;
            low[i]=M;
            for(int j=0;j<M;j++){
                float w=(float)Math.min((f-edge[j])/(edge[j+1]-edge[j]),(edge[j+2]-f)/(edge[j+2]-edge[j+1]));
                if(w>0){bank[i][j]=w;low[i]=Math.min(low[i],j);high[i]=j+1;}
            }
        }
    }
    public void reset() {
        Arrays.fill(carry,0); Arrays.fill(average,0); offset=0;
        for(Layer l:layers)l.reset();
    }
    public float accept(short[] data) {
        if(data.length!=320) throw new IllegalArgumentException("20 ms frame required");
        double sum=0;
        for(float x:carry)sum+=x;
        for(short x:data)sum+=x/32768f;
        double mean=sum/N;
        for(int i=0;i<N;i++){
            double v=i<192?carry[i]:data[i-192]/32768f;
            real[reverse[i]]=(v-mean)*hann[i]; imag[i]=0;
        }
        for(int j=0;j<192;j++) carry[j]=data[128+j]/32768f;
        for(int size=2;size<=N;size*=2){
            int half=size/2,step=N/size;
            for(int a=0;a<N;a+=size)for(int j=0;j<half;j++){
                int i=a+j,k=i+half,n=j*step;
                double r=real[k]*cs[n]-imag[k]*sn[n], t=real[k]*sn[n]+imag[k]*cs[n];
                real[k]=real[i]-r;imag[k]=imag[i]-t;
                real[i]+=r;imag[i]+=t;
            }
        }
        Arrays.fill(mel,0);
        for(int i=0;i<bank.length;i++){
            float e=(float)(real[i]*real[i]+imag[i]*imag[i]);
            for(int j=low[i];j<high[i];j++) mel[j]+=e*bank[i][j];
        }
        float avg=0;
        for(int j=0;j<M;j++){mel[j]=(float)Math.log(mel[j]+1e-8);avg+=mel[j];}
        for(int j=0;j<M;j++)mel[j]=(mel[j]-avg/M)*.38f;
        float[] x=mel;
        for(Layer l:layers)x=l.apply(x);
        float z=bias;
        for(int j=0;j<M;j++)z+=head[j]*x[j];
        average[offset]=(float)(1/(1+Math.exp(-z)));
        offset=(offset+1)%4;
        return (average[0]+average[1]+average[2]+average[3])*.25f;
    }
}
