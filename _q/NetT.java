
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
public class NetT {
  public static void main(String[] a) throws Exception {
    HttpClient c = HttpClient.newHttpClient();
    try {
      HttpResponse<String> r = c.send(HttpRequest.newBuilder(URI.create("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=sh600926,day,,,3,qfq")).build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("status=" + r.statusCode() + " len=" + r.body().length());
    } catch (Exception e) {
      System.out.println("FAILED: " + e.getMessage());
    }
    System.out.println("proxyHost=" + System.getProperty("https.proxyHost") + " useSystemProxies=" + System.getProperty("java.net.useSystemProxies"));
  }
}
