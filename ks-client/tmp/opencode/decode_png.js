const fs=require('fs'), zlib=require('zlib');
function decode(path){
 const b=fs.readFileSync(path); let p=8; let w,h,bit,ct,idat=[];
 while(p<b.length){const len=b.readUInt32BE(p);const type=b.toString('ascii',p+4,p+8);const data=b.subarray(p+8,p+8+len);
  if(type==='IHDR'){w=data.readUInt32BE(0);h=data.readUInt32BE(4);bit=data[8];ct=data[9];}
  else if(type==='IDAT'){idat.push(data);} else if(type==='IEND')break; p+=12+len;}
 const raw=zlib.inflateSync(Buffer.concat(idat)); const bpp=ct===6?4:ct===2?3:ct===3?1:1; const stride=w*bpp; const out=Buffer.alloc(h*stride);
 let o=0;
 for(let y=0;y<h;y++){const f=raw[o++];const line=raw.subarray(o,o+stride);o+=stride;const prev=y?out.subarray((y-1)*stride,y*stride):Buffer.alloc(stride);const cur=out.subarray(y*stride,(y+1)*stride);
  for(let x=0;x<stride;x++){const a=x>=bpp?cur[x-bpp]:0;const bb=prev[x];const c=x>=bpp?prev[x-bpp]:0;let v=line[x];
   if(f===1)v+=a; else if(f===2)v+=bb; else if(f===3)v+=Math.floor((a+bb)/2); else if(f===4){const pp=a+bb-c,pa=Math.abs(pp-a),pb=Math.abs(pp-bb),pc=Math.abs(pp-c);v+=(pa<=pb&&pa<=pc)?a:(pb<=pc?bb:c);}
   cur[x]=v&255;}}
 return {w,h,ct,bpp,data:out};
}
for(const path of process.argv.slice(2)){
 const {w,h,ct,bpp,data}=decode(path); console.log(path,w,h,'ct',ct,'bpp',bpp);
 // print unique color counts excluding transparent
 const counts=new Map();
 for(let y=0;y<h;y++)for(let x=0;x<w;x++){let i=(y*w+x)*bpp; let r,g,bl,a=255;
  if(ct===6){r=data[i];g=data[i+1];bl=data[i+2];a=data[i+3];}
  else if(ct===2){r=data[i];g=data[i+1];bl=data[i+2];}
  else if(ct===3){r=-1;g=-1;bl=-1;const idx=data[i];const key=`pal:${idx}`;counts.set(key,(counts.get(key)||0)+1);continue;}
  else {r=data[i];g=data[i];bl=data[i];}
  const key=a===0?'transparent':`${r},${g},${bl},${a}`; counts.set(key,(counts.get(key)||0)+1);}
 console.log([...counts.entries()].sort((a,b)=>b[1]-a[1]).slice(0,10));
}
