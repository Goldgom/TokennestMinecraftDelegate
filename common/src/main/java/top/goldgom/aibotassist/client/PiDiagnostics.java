package top.goldgom.aibotassist.client;
import java.nio.file.*;
public final class PiDiagnostics {
 private PiDiagnostics(){}
 public static Path resolve(Path working,String configured){
  Path entry=Path.of(configured);if(entry.isAbsolute())return entry.normalize();
  Path base=working.toAbsolutePath().normalize();
  // Only exact configured relative entry; bounded parent search supports Loom fabric/run.
  for(int i=0;i<5 && base!=null;i++,base=base.getParent()){
   Path candidate=base.resolve(entry).normalize();
   if(Files.isRegularFile(candidate))return candidate;
  }
  return working.toAbsolutePath().resolve(entry).normalize();
 }
 public static String explain(Throwable e){
  for(Throwable cause=e;cause!=null;cause=cause.getCause()){
   if(cause instanceof ClientServerApi.Failure)return cause.getMessage();
   if(cause instanceof IncompatibleServer)return "服务器模组版本过旧，请将客户端和服务器同时更新到支持大方案与固定原点的版本。";
   if(cause instanceof MissingRuntime)return "找不到Pi入口文件：请在高级设置页填写正确的index.mjs路径或留空使用内嵌运行时。";
   if(cause instanceof StartFailure)return "Pi运行器无法启动：请留空使用内嵌运行时，或检查自定义运行器路径与权限。";
   if(cause instanceof TurnDeadline)return "连续3分钟未收到模型服务任何心跳且无本地工具响应，连接或运行器已失联并停止；已完成操作保留。";
   if(cause instanceof top.goldgom.aibotassist.ModelProtocol.ResponseFailure rf)return rf.getMessage();
   if(cause instanceof java.net.http.HttpTimeoutException hte){
    String m=hte.getMessage()==null?"":hte.getMessage();
    if(m.startsWith("socket_dead_timeout"))return "模型服务连接中断（连续60秒未收到任何数据或保活心跳），请检查网络后重试。";
    if(m.startsWith("first_byte_timeout"))return "模型服务建立响应头超时（连接未响应），请检查网络或代理设置。";
    return "模型HTTP连接无响应超时，请检查网络或代理设置。";
   }
   if(cause instanceof javax.net.ssl.SSLException)return "TLS/SSL 安全连接握手失败，请检查API地址证书或本地HTTP代理配置。";
   if(cause instanceof java.net.ConnectException)return "无法连接模型服务或本地代理，请检查网络连接与代理端口。";
   if(cause instanceof HttpFailure h)return switch(h.code){
    case 400->"请求格式或模型能力不兼容（HTTP400）；检查模型接口类型（auto/chat/responses）及视野图片支持。";
    case 401->"API认证失败（HTTP401）：密钥无效或登录已过期，请在设置中重新登录或更新密钥。";
    case 402->"账户余额或配额不足（HTTP402），请检查服务商账单状态。";
    case 403->"API访问被拒绝（HTTP403）：请检查账户渠道或模型访问权限。";
    case 404->"API接口或模型不存在（HTTP404）：检查 /v1 地址、模型ID及接口类型。";
    case 408->"上游模型服务等待超时（HTTP408），请稍后重试。";
    case 422->"模型参数校验未通过（HTTP422）：请尝试切换模型接口类型（Chat / Responses）。";
    case 429->"API触发限流或额度不足（HTTP429），请稍后重试或检查账户配额。";
    case 502,503,504->"上游模型网关繁忙或不可用（HTTP"+h.code+"），请稍后再试。";
    default->"模型服务返回HTTP"+h.code+"；未显示原始响应以保护凭据。";
   };
   if(cause instanceof java.util.concurrent.TimeoutException)return "服务器工具结果超时，可能部分完成；停止且不自动重试。";
  }
  return "Pi运行异常：检查模型是否支持工具调用（Function Calling）或查看设置连接状态；操作可能部分完成，不自动重试。";
 }
 public static final class IncompatibleServer extends Exception{}
 public static final class MissingRuntime extends Exception{}
 public static final class StartFailure extends Exception{public StartFailure(Throwable e){super(e);}}
 public static final class TurnDeadline extends Exception{}
 public static final class HttpFailure extends Exception{
  public final int code;
  public final long retryAfterMs;
  public HttpFailure(int code){this(code,0L);}
  public HttpFailure(int code,long retryAfterMs){this.code=code;this.retryAfterMs=retryAfterMs;}
 }
}
