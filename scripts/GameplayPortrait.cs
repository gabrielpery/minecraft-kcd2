// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Globalization;
using System.IO.MemoryMappedFiles;
using System.Threading;

namespace MineCome.Probes {
    // One optional mapping per Play run. Host writes camera samples only.
    // Minecraft reads one seqlock snapshot. Only the compositor worker writes
    // the capability (104) and the generation it actually presented (12).
    public sealed class GameplayPortrait : IDisposable {
        const int Magic=0x31504344, Size=128;
        readonly MemoryMappedFile file;
        readonly MemoryMappedViewAccessor view;
        readonly float[] values=new float[16];
        int sequence,latest,current;
        public bool Available => view.ReadInt32(104)==1;
        public int Displayed => current>0 && Available && view.ReadInt32(12)==current ? current : 0;
        public GameplayPortrait(string run) {
            if(run==null || run.Length!=32) throw new ArgumentException("Invalid portrait run.");
            var key=Convert.FromHexString(run);
            try {
                file=MemoryMappedFile.CreateNew(@"Local\MineComePortraitV1_"+run,Size);
                view=file.CreateViewAccessor(0,Size);
                view.WriteArray(112,key,0,key.Length);
                view.Write(0,Magic);
            } catch { Dispose(); throw; }
        }
        void Commit(int shot,long utc) {
            view.Write(4,++sequence);
            Thread.MemoryBarrier();
            view.Write(8,shot);
            view.Write(16,utc);
            if(shot!=0)view.WriteArray(24,values,0,values.Length);
            Thread.MemoryBarrier();
            view.Write(4,++sequence);
            current=shot;
        }
        public void Clear(){
            if(current!=0)Commit(0,0);
        }
        // A missing or malformed visual sample never invalidates a real
        // dialogue response. A withdrawn shot cannot be reused.
        public bool Publish(string payload,long sentUtc,int requestedAck) {
            long age=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()-sentUtc;
            if(!Available || age<0 || age>150 || string.IsNullOrEmpty(payload) || payload.Length>320) {
                Clear();return false;
            }
            var data=payload.Split(' ');
            if(data.Length!=18 || !int.TryParse(data[0],NumberStyles.None,CultureInfo.InvariantCulture,out var shot) ||
               shot<=0 || shot>10000000 || (shot!=current && shot<=latest) ||
               (data[1]!="0" && (data[1]!="1" || shot!=requestedAck || shot!=current))) {
                Clear();return false;
            }
            for(int i=0;i<values.Length;i++){
                if(!float.TryParse(data[i+2],NumberStyles.AllowDecimalPoint|NumberStyles.AllowLeadingSign,
                         CultureInfo.InvariantCulture,out float v) || !float.IsFinite(v) || Math.Abs(v)>16) {
                    Clear();return false;
                }
                values[i]=v;
            }
            latest=shot;
            Commit(shot,sentUtc);
            return true;
        }
        public void Dispose(){
            try {Clear();} finally {view?.Dispose();file?.Dispose();}
        }
    }
}
