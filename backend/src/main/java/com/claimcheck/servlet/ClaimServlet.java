package com.claimcheck.servlet;

import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import com.claimcheck.dao.ClaimDao;
import com.claimcheck.model.Adjudication;
import com.claimcheck.model.Claim;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

@WebServlet("/api/claims/*")
public class ClaimServlet extends HttpServlet {

    private static final Set<String> DECISIONS = Set.of("FIX_DOC", "FIX_CODE", "ACCEPT", "CONFIRM");
    private final ClaimDao claimDao = new ClaimDao();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 2 && "adjudicate".equals(seg[1])) {
                long claimId = WebUtil.parseId(seg[0], "声明 ID");
                Claim claim = claimDao.find(claimId);
                if (claim == null) throw new BizException(404, "声明不存在");
                Map<String, Object> b = WebUtil.bodyMap(req);
                String decision = WebUtil.str(b, "decision");
                if (decision == null || !DECISIONS.contains(decision)) {
                    throw new BizException(400, "裁决只能是 FIX_DOC / FIX_CODE / ACCEPT / CONFIRM");
                }
                String note = WebUtil.str(b, "note");
                if (note != null && note.length() > 500) note = note.substring(0, 500);
                Adjudication a = claimDao.addAdjudication(claimId, decision, note);
                WebUtil.ok(resp, a);
                return;
            }
            throw new BizException(404, "接口不存在");
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    /** 删除一条人工裁决（退错/改主意）：DELETE /api/claims/{claimId}/adjudications/{adjId} */
    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 3 && "adjudications".equals(seg[1])) {
                long claimId = WebUtil.parseId(seg[0], "声明 ID");
                long adjId = WebUtil.parseId(seg[2], "裁决 ID");
                if (!claimDao.deleteAdjudication(claimId, adjId)) {
                    throw new BizException(404, "裁决记录不存在");
                }
                WebUtil.ok(resp, null);
                return;
            }
            throw new BizException(404, "接口不存在");
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }
}
