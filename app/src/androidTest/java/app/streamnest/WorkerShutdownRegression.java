package app.streamnest;
import android.app.*;import android.content.*;import android.os.*;import java.io.*;import java.util.concurrent.atomic.*;
final class WorkerShutdownRegression {
 static void waitFor(java.util.function.BooleanSupplier check,long ms,String msg)throws Exception{long end=SystemClock.elapsedRealtime()+ms;while(!check.getAsBoolean()&&SystemClock.elapsedRealtime()<end)Thread.sleep(50);if(!check.getAsBoolean())throw new AssertionError(msg);}
 static RemoteTorrentEngine start(Context c,File root)throws Exception{return start(c,root,"magnet:?xt=urn:btih:0000000000000000000000000000000000000000");}
 static RemoteTorrentEngine start(Context c,File root,String source)throws Exception{return start(c,root,source,0);}
 static RemoteTorrentEngine start(Context c,File root,String source,int ignoredMessages)throws Exception{RemoteTorrentEngine e=new RemoteTorrentEngine(c){
  @Override boolean ownProcess(){return false;}
  @Override void send(int type){if((ignoredMessages & (1 << type)) == 0)super.send(type);}
 };Thread run=new Thread(()->{try{e.start(source,root);}catch(Exception ignored){e.closed=true;}},"isolated-worker-test");run.start();waitFor(()->e.attached,12000,"Worker handshake missing");return e;}
 static Bundle run(Instrumentation test)throws Exception{Context c=test.getTargetContext();RemoteTorrentEngine e=null;int frozen=0;try{
  File root=new File(CacheLocation.current(c),"ab".repeat(32));root.mkdirs();
  java.net.ServerSocket server=new java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"));java.util.concurrent.CountDownLatch accepted=new java.util.concurrent.CountDownLatch(1),release=new java.util.concurrent.CountDownLatch(1);Thread stalled=new Thread(()->{try(java.net.Socket socket=server.accept()){accepted.countDown();release.await(20,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception ignored){}},"blocked-worker-io");stalled.start();
  try{e=start(c,root,"http://127.0.0.1:"+server.getLocalPort()+"/blocked.torrent",1 << EngineWorkerService.ABORT);HomeRegression.check(accepted.await(15,java.util.concurrent.TimeUnit.SECONDS),"Controlled worker operation did not start");long stopAt=SystemClock.elapsedRealtime();e.close();HomeRegression.check(e.stoppedConfirmed&&SystemClock.elapsedRealtime()-stopAt<4500,"STOP watchdog did not end blocked I/O with ABORT suppressed");}finally{release.countDown();server.close();stalled.join(1000);}
  try(java.net.ServerSocket blocked=new java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))){
   e=start(c,root,"http://127.0.0.1:"+blocked.getLocalPort()+"/blocked-control.torrent",(1 << EngineWorkerService.STOP) | (1 << EngineWorkerService.ABORT));
   blocked.setSoTimeout(15000);
   try(java.net.Socket ignored=blocked.accept()){
    e.close();
    HomeRegression.check(e.stoppedConfirmed&&!RemoteTorrentEngine.protectedRoots().contains(root),"Unbind watchdog did not stop unresponsive worker");
   }
  }
e=start(c,root);RemoteTorrentEngine first=e;frozen=e.pid;android.os.Process.sendSignal(frozen,19);boolean refused=false;try{e.close();}catch(IllegalStateException protectedWriter){refused=true;}HomeRegression.check(StreamService.startupBlocked(),"Source cycling allowed while a worker is unconfirmed");HomeRegression.check(refused&&!e.stoppedConfirmed&&RemoteTorrentEngine.protectedRoots().contains(root),"Unconfirmed death released a cache lease");
  android.os.Process.sendSignal(frozen,18);frozen=0;waitFor(()->first.died.getCount()==0,8000,"Token-authorized self abort did not stop worker without process list");e.close();HomeRegression.check(!StreamService.startupBlocked(),"Confirmed death still blocks source switching");HomeRegression.check(!RemoteTorrentEngine.protectedRoots().contains(root),"Dead worker lease retained");
  for(int n=0;n<3;n++){e=start(c,root);e.close();HomeRegression.check(e.stoppedConfirmed&&!RemoteTorrentEngine.protectedRoots().contains(root),"Repeated retry leaked reservation");}
  Bundle out=new Bundle();out.putString("result","PASS: independent unbind watchdog with STOP and ABORT suppressed; STOP watchdog ends blocked worker I/O with ABORT suppressed; fully frozen worker keeps cache protected; queued self-abort confirms death without process-list lookup; cleanup retry and three same-cache worker restarts succeed");return out;
 }finally{if(frozen>0)android.os.Process.sendSignal(frozen,18);if(e!=null)try{e.close();}catch(Exception ignored){}}}
}
