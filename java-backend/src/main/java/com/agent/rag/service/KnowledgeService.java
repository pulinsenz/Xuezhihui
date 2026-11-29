package com.agent.rag.service;

import com.agent.rag.dto.req.KnowledgeCreateRequest;
import com.agent.rag.dto.req.KnowledgeUpdateRequest;
import com.agent.rag.dto.req.MemberInviteRequest;
import com.agent.rag.dto.req.RetrievalTestRequest;
import com.agent.rag.dto.resp.KnowledgeDocVO;
import com.agent.rag.dto.resp.KnowledgeInvitationVO;
import com.agent.rag.dto.resp.MemberVO;
import com.agent.rag.dto.resp.RetrievalTestVO;
import com.agent.rag.dto.resp.UserStatsVO;
import com.agent.rag.dto.resp.KnowledgeVO;
import com.agent.rag.entity.Knowledge;
import com.agent.rag.entity.KnowledgeDoc;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 知识库服务
 *
 * @author pulinsenz
 */
public interface KnowledgeService {

    /**
     * 创建知识库
     */
    Long createKnowledge(KnowledgeCreateRequest request);

    /**
     * 更新知识库信息（名称/封面/简介/是否公开），仅作者可操作
     */
    void updateKnowledge(KnowledgeUpdateRequest request);

    /**
     * 我的知识库列表（我拥有的 + 我收藏的，含文档数/作者/浏览量/收藏量）
     */
    List<KnowledgeVO> listMyKnowledge();

    /**
     * 公开知识库列表（isPublic=1 且未删除，含自己的公开库），关键词可选
     */
    List<KnowledgeVO> listPublicKnowledge(String keyword);

    /**
     * 获取本人知识库（校验所属人，不存在或无权抛异常）
     */
    Knowledge getOwnedKnowledge(Long knowledgeId);

    /**
     * 获取本人或协作者可管理的知识库（上传/删除文档等文档操作）
     */
    Knowledge getManageableKnowledge(Long knowledgeId);

    /**
     * 获取当前用户可查看的知识库（作者/协作者/已收藏/公开）
     */
    Knowledge getViewableKnowledge(Long knowledgeId);

    /**
     * 知识库详情（可查看者访问，返回富化 VO；外部查看者浏览量 +1）
     */
    KnowledgeVO getKnowledgeDetail(Long knowledgeId);

    /**
     * 删除知识库及其文档
     */
    void deleteKnowledge(Long knowledgeId);

    /**
     * 上传文档：存文件 + 记元数据 + 提交向量化任务（Redis 消息队列），返回任务 id 供前端轮询。
     * 同知识库内存在相同内容文件时：创建记录但跳过向量化（SKIPPED），返回 null 提示重复。
     */
    String uploadDoc(Long knowledgeId, MultipartFile file);

    /**
     * 文档强制/重新入库（SKIPPED 重复文件强制向量化、FAILED/PENDING/REMOVED 重试），返回任务 id
     */
    String reVectorizeDoc(Long knowledgeId, Long docId);

    /**
     * 移除入库：删除文档向量（保留文档记录），状态置为 REMOVED（未入库）
     */
    void removeVector(Long knowledgeId, Long docId);

    /**
     * 删除单个文档：逻辑删除（来源=用户）+ 删除该文档向量，用户可自恢复
     */
    void deleteDoc(Long knowledgeId, Long docId);

    /**
     * 彻底删除单个文档：逻辑删除并标记 purged，前端「已删除」列表不再展示、用户不可自恢复。
     * 本地文件保留，向量一并清除。普通文档与已删除文档均可彻底删除。
     */
    void purgeDoc(Long knowledgeId, Long docId);

    /**
     * 恢复用户自己删除的文档：仅 user 来源可恢复，管理员删除的拒绝；恢复后重新入库
     *
     * @return 重新入库的任务 id
     */
    String restoreDoc(Long knowledgeId, Long docId);

    /**
     * 批量移除入库：删除所选文档向量（保留文档记录），返回成功处理的文档数
     */
    int batchRemoveVector(Long knowledgeId, List<Long> docIds);

    /**
     * 批量删除文档：逻辑删除（来源=用户）+ 删除各文档向量，返回成功删除的文档数
     */
    int batchDeleteDocs(Long knowledgeId, List<Long> docIds);

    /**
     * 批量入库：为所选文档逐个提交向量化任务（已入库/已删除自动跳过），返回任务 id 列表
     */
    List<String> batchVectorize(Long knowledgeId, List<Long> docIds);

    /**
     * 知识库文档列表（deleted 过滤：null=全部/0=正常/1=已删除；
     * category 向量状态过滤：null/all=全部, vectorized=已入库, unvectorized=未入库。
     * 外部查看者（非作者/协作者）强制只看正常文档）
     */
    List<KnowledgeDocVO> listDocs(Long knowledgeId, Integer deleted, String category);

    List<KnowledgeDocVO> listDocs(Long knowledgeId, Integer deleted, String category, boolean includeProgress);

    /**
     * 获取当前用户可查看的文档（校验知识库可查看 + 文档属于该知识库），供「打开/下载」取原始文件
     */
    KnowledgeDoc getViewableDoc(Long knowledgeId, Long docId);

    /**
     * 文档切片详情（文本列表），未入库返回空列表；可查看者均可访问
     */
    List<String> listDocChunks(Long knowledgeId, Long docId);

    RetrievalTestVO testRetrieval(Long knowledgeId, RetrievalTestRequest request);

    /**
     * 收藏知识库（仅他人公开库），收藏后出现在自己的知识库列表
     */
    void favorite(Long knowledgeId);

    /**
     * 取消收藏知识库
     */
    void unfavorite(Long knowledgeId);

    /**
     * 复制知识库：复制者为新作者，复制其下文档并重新入库
     *
     * @return 新知识库 id
     */
    Long copyKnowledge(Long knowledgeId);

    /**
     * 上传封面图片，返回可访问 URL
     */
    String uploadCover(MultipartFile file);

    /**
     * 协作者列表（仅作者）
     */
    List<MemberVO> listMembers(Long knowledgeId);

    /**
     * 邀请协作者（仅作者，按 userId 或 userAccount）
     */
    void addMember(Long knowledgeId, MemberInviteRequest request);

    /**
     * 消息中心：当前用户收到/发出的知识库邀请消息
     */
    List<KnowledgeInvitationVO> listInvitations();

    /**
     * 标记邀请为已读
     */
    void readInvitation(Long invitationId);

    /**
     * 接受邀请，成为协作者
     */
    Long acceptInvitation(Long invitationId);

    /**
     * 拒绝邀请
     */
    void rejectInvitation(Long invitationId);

    /**
     * 移除协作者（仅作者）
     */
    void removeMember(Long knowledgeId, Long userId);

    /**
     * 用户业务数据统计（工具 Agent 回调），跨用户时按 userId 精确过滤
     */
    UserStatsVO getUserStats(Long userId);
}
