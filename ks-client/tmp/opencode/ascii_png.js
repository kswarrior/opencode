const fs=require('fs'), zlib=require('zlib');
function decode(path){
 const b=fs.readFileSync(path); let p=8; let w,h,bit,ct,idat=[],plte=null,trns=null;
 while(p<b.length){const len=b.readUInt32BE(p);const type=b.toString('ascii',p+4,p+8);const data=b.subarray(p+8,p+8+len);
  if(type==='IHDR'){w=data.readUInt32BE(0);h=data.readUInt32BE(4);bit=data[8];ct=data[9];}
  else if(type==='PLTE'){plte=data;}
  else if(type==='tRNS'){trns=data;}
  else if(type==='IDAT'){idat.push(data);} else if(type==='IEND')break; p+=12+len;}
 const raw=zlib.inflateSync(Buffer.concat(idat)); const bpp=ct===6?4:ct===2?3:ct===3?1:1; const stride=w*bpp; const out=Buffer.alloc(h*stride);
 let o=0;
 for(let y=0;y<h;y++){const f=raw[o++];const line=raw.subarray(o,o+stride);o+=stride;const prev=y?out.subarray((y-1)*stride,y*stride):Buffer.alloc(stride);const cur=out.subarray(y*stride,(y+1)*stride);
  for(let x=0;x<stride;x++){const a=x>=bpp?cur[x-bpp]:0;const bb=prev[x];const c=x>=bpp?prev[x-bpp]:0;let v=line[x];
   if(f===1)v+=a; else if(f===2)v+=bb; else if(f===3)v+=Math.floor((a+bb)/2); else if(f===4){const pp=a+bb-c,pa=Math.abs(pp-a),pb=Math.abs(pp-bb),pc=Math.abs(pp-c);v+=(pa<=pb&&pa<=pc)?a:(pb<=pc?bb:c);}
   cur[x]=v&255;}}
 return {w,h,ct,bpp,data:out,plte,trns};
}
const path=process.argv[2]; const {w,h,ct,bpp,data,plte,trns}=decode(path);
function px(x,y){let i=(y*w+x)*bpp; if(ct===6)return [data[i],data[i+1],data[i+2],data[i+3]]; if(ct===2)return [data[i],data[i+1],data[i+2],255]; if(ct===3){const n=data[i];return [plte[n*3],plte[n*3+1],plte[n*3+2],trns&&n<trns.length?trns[n]:255];} return [data[i],data[i],data[i],255];}
let chars=' .:-=+*#%@';
for(let y=0;y<h;y++){let line='';for(let x=0;x<w;x++){const [r,g,b,a]=px(x,y); if(a===0){line+=' ';continue;} const lum=(r+g+b)/3; line+=chars[Math.min(9,Math.floor(lum/256*10))];} console.log(line);}
console.log('colors:');
const seen=new Map();for(let y=0;y<h;y++)for(let x=0;x<w;x++){const p=px(x,y);const k=p.join(',');seen.set(k,(seen.get(k)||0)+1);} console.log([...seen.entries()].sort((a,b)=>b[1]-a[1]).slice(0,20));
