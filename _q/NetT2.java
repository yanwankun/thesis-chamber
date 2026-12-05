
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.InetAddress;
public class NetT2 {
  public static void main(String[] a) throws Exception {
    for (InetAddress addr : InetAddress.getAllByName("web.ifzq.gtimg.cn")) {
      System.out.println("dns: " + addr);
    }
    HttpClient c = HttpClient.newBuilder().build();
    try {
      HttpResponse<String> r = c.send(HttpRequest.newBuilder(URI.create("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=sh600926,day,,,3,qfq")).build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("status=" + r.statusCode());
    } catch (Exception e) {
      System.out.println("v6-default FAILED: " + e.getMessage());
    }
    HttpClient c4 = HttpClient.newBuilder().build();
    System.setProperty("java.net.preferIPv4Stack", "true");
    try {
      HttpResponse<String> r = c4.send(HttpRequest.newBuilder(URI.create("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=sh600926,day,,,3,qfq")).build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("ipv4 status=" + r.statusCode());
    } catch (Exception e) {
      System.out.println("ipv4 FAILED: " + e.getMessage());
    }
  }
}
