package demo;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;

/** 演示用：只挂一个 servlet，不暴露任何可数的路由级注解 */
@WebServlet("/api/demo")
public class DemoServlet extends HttpServlet {

    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_VOLUNTEER = "VOLUNTEER";
}
