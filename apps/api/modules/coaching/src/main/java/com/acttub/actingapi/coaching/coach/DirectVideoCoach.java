package com.acttub.actingapi.coaching.coach;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.observation.EmptyReplyException;
import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.observation.ReplyTrace;
import com.acttub.actingapi.integration.media.FaceMosaic;
import com.acttub.actingapi.integration.media.FaceMosaicRenderer;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmPrompt;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import com.acttub.actingapi.platform.json.LenientJson;

/** 배우의 연습 영상을 직접 보고 답하는 코치(Gemini). 배우 말의 분류는 영상 없는 따로의 호출이다. */
final class DirectVideoCoach implements Coach {
    private static final Logger LOG = LoggerFactory.getLogger(DirectVideoCoach.class);
    /** 노트의 다음 촬영에는 행동만 남긴다 — "그 해석이면 ~"의 앞말을 뗀다(dev 시험 10/11). */
    private static final java.util.regex.Pattern READING_LEAD =
            java.util.regex.Pattern.compile("^(?:그|이|말한) ?해석(?:이면|대로라면|대로면|대로)[,]?\\s*");

    private final DirectVideoModel model;
    private final CoachVideoSource videos;
    private final CoachVideoUpload uploads;
    private final FailureReporter failures;
    private final LlmTelemetry telemetry;
    // 자문위원 연습만 코치 성격을 번갈아 받는다(SOMA-622). 그 밖의 배우는 늘 기본 성격이다.
    private final CoachPersonas personas;
    // 리딩 녹음으로 시작한 회차(SOMA-791)의 소리와 대본. 없으면 그 회차는 답하지 못하고 닫힌다.
    private final CoachReadingAudio readingAudio;
    private final CoachPro coachPro;
    private final CoachProMemory proMemory;
    private final ModelOptions models;
    private final ReplyOptions options;
    /** 한 대화 안에서 올린 영상을 다시 쓴다(SOMA-735). NONE 이면 답마다 올리고 지운다(롤백). */
    private final CoachVideoCache videoCache;
    /** 코칭 1층 관찰 A/B(SOMA-815). NONE 이면 칸이 없다(롤백). */
    static final String LAYER1 = "layer1";
    /**
     * 1층 관찰을 받는 연습인데 아직 관찰이 안 끝난 답(SOMA-815). 운영 Pro 18건에서 코치가 관찰 없이 먼저 말한 행동이 관찰·영상과
     * 어긋났고, 관찰이 온 뒤에도 그 말을 이어 갔다. 그래서 관찰이 오기 전에는 행동을 짚지 않고 의도부터 묻는다.
     */
    static final String LAYER1_WAIT = """
            ## 1층 관찰 대기
            이 영상의 서버 관찰이 아직 오지 않았다. 아래 과제가 영상 속 행동을 짚으라고 해도, 이번 답에서는 배우의 시선·손·표정·몸 움직임을 근거로 짚거나 단정하지 않는다.
            배우가 이 장면에서 무엇을 하려 했는지, 배우가 적은 고민이 무엇인지부터 묻는다. 이 칸의 존재를 배우에게 말하지 않는다.

            """;
    private final CoachLayerOne layerOne;
    /** 얼굴 가리기 회차(practice.start)의 원본을 가린 사본으로 바꾼다. NONE 이면 그런 회차는 원본을 올리지 않고 실패한다. */
    private final FaceMosaic faceMosaic;

    /**
     * 비교 모델은 새 대화 가운데 정해 둔 비율에만 쓴다. Pro 전용이면 무료 대화에는 쓰지 않는다.
     * 분류 모델이 없으면 기본 모델을 쓰고 보낼 기록 수가 0이면 자르지 않는다.
     */
    record ModelOptions(DirectVideoModel alternate, int alternateShare, boolean alternateProOnly,
            DirectVideoModel classifier, int classifyHistory) {
        ModelOptions {
            alternateShare = alternate == null ? 0 : Math.clamp(alternateShare, 0, 100);
            classifyHistory = Math.max(0, classifyHistory);
        }
    }

    /**
     * 회차마다 고정할 지시와 영상을 보낼 범위(SOMA-1063). 공통 지시는 둘째 답부터 고정할 수 있다.
     * 예산은 코치 답의 환산 입력 토큰만 세고, 0이면 제한이 없다.
     */
    record ReplyOptions(boolean stablePrefix, boolean staticRulesInPrefix, long videoTokenBudget,
            boolean freeVideoFirstOnly) {
        ReplyOptions {
            videoTokenBudget = Math.max(0, videoTokenBudget);
        }
    }

    DirectVideoCoach(DirectVideoModel model, CoachVideoSource videos, ObjectStorage storage,
            FailureReporter failures, LlmTelemetry telemetry, CoachPersonas personas,
            CoachVideoCache videoCache, CoachLayerOne layerOne, FaceMosaic faceMosaic, CoachReadingAudio readingAudio,
            CoachPro coachPro, CoachProMemory proMemory, ModelOptions models, ReplyOptions options) {
        AppResources.initialize(CoachPrompt.class, DirectVideoPrompts.class);
        this.model = model;
        this.videos = videos;
        this.uploads = new CoachVideoUpload(model, storage, CoachVideoUpload.PROCESSING);
        this.failures = failures;
        this.telemetry = telemetry;
        this.personas = personas == null ? CoachPersonas.NONE : personas;
        this.videoCache = videoCache == null ? CoachVideoCache.NONE : videoCache;
        this.layerOne = layerOne == null ? CoachLayerOne.NONE : layerOne;
        this.faceMosaic = faceMosaic == null ? FaceMosaic.NONE : faceMosaic;
        this.readingAudio = readingAudio == null ? CoachReadingAudio.NONE : readingAudio;
        this.coachPro = coachPro == null ? CoachPro.NONE : coachPro;
        this.proMemory = proMemory;
        this.models = models;
        this.options = options;
    }

    /** 코치 답 입력 토큰의 환산값(SOMA-1063). 캐시 적중분은 단가가 10%라 10%로 센다(올림). 모르면 0. */
    static long weightedInput(com.acttub.actingapi.platform.observability.LlmTokens tokens) {
        if (tokens == null || tokens.input() == null) return 0;
        long cached = tokens.cachedInput() == null ? 0 : Math.max(0, Math.min(tokens.cachedInput(), tokens.input()));
        return tokens.input() - cached + (cached + 9) / 10;
    }

    /**
     * 스트리밍은 숨은 칸을 거르고 보이는 글을 바로 보낸다. 이어 찍기 첫 답·소리 없는 영상·무료 마지막 답은
     * 선택이나 검사를 마친 뒤 한 번에 보낸다. 다듬어진 최종 답은 저장된 글로 화면을 갱신할 때 쓰인다.
     */
    @Override
    public CoachResult turn(CoachSessionSnapshot session, String actorText, UUID operationId, CoachStream stream) {
        return new Turn(session, actorText, operationId).run(stream);
    }

    /** 한 요청에서만 쓰는 판단과 자원. 분류와 고정 응답은 영상 준비 실패 처리 범위 밖이다. */
    private final class Turn {
        private final TurnTrace trace = new TurnTrace();
        private final Media media = new Media();
        private final CoachSessionSnapshot session;
        private final String actorText;
        private final UUID operationId;
        private final boolean first;
        private final boolean followUp;
        private final PurposeRouter.Purpose purpose;
        private final boolean talk;
        private final boolean listen;
        private final Locale language;
        private final boolean korean;
        private final CoachPersona persona;
        private final ActorCoaching coaching;
        private final TurnPro pro;
        private final String arm;
        private final DirectVideoModel speaker;
        private final boolean actorFinished;
        private final boolean turnBudget;
        private final Branch branch;
        private final PurposeRouter.Turn purposeTurn;
        private final List<String> earlier;

        Turn(CoachSessionSnapshot session, String actorText, UUID operationId) {
            this.session = java.util.Objects.requireNonNull(session, "coach session");
            this.actorText = actorText;
            this.operationId = operationId;
            first = session.turns().isEmpty();
            purpose = PurposeLoop.of(session);
            talk = purpose != null && purpose.talk();
            listen = purpose != null && purpose.listen();
            language = DirectVideoPracticeLoop.replyLanguage(session, actorText);
            korean = language == null || "ko".equals(language.getLanguage());

            String id = purpose == null ? personaId(session, operationId) : "";
            if (CoachPersona.ACTOR_PROFILE.equals(id)) {
                coaching = ActorCoaching.parse(session.priorForModel().coachingProfile());
                persona = CoachPersona.ofProfile(coaching, korean);
            } else {
                coaching = null;
                persona = id.isEmpty() ? CoachPersona.NONE : new CoachPersona(id, personas.text(id, korean).orElse(""));
            }
            pro = pro(session);
            arm = purpose == null ? coachArm(session, pro) : "a";
            speaker = "b".equals(arm) && models.alternate() != null ? models.alternate() : model;

            actorFinished = DialogueProgress.actorFinished(actorText);
            earlier = session.turns().stream().filter(CoachTurnSnapshot::byCoach).map(CoachTurnSnapshot::text).toList();
            followUp = !first && actorText != null;
            ReplyBudget budget = ReplyBudget.threeLayers(followUp ? session.freeReplyCap() : 0);
            turnBudget = budget.closesAfter(earlier.size());
            branch = followUp && purpose == null ? practiceReply(budget) : null;
            purposeTurn = followUp && purpose != null ? purposeReply(budget) : null;
            trace.classifiedNanos = System.nanoTime();
        }

        CoachResult run(CoachStream stream) {
            if ((purposeTurn != null && purposeTurn.end()) || (branch != null && PracticeLoopRouter.END.equals(branch.doing()))) {
                return close();
            }
            if (video() && DirectVideoPracticeLoop.tooShort(session)) {
                return reject("too_short", DirectVideoPracticeLoop.tooShortMessage(language));
            }
            if (first && talk && korean && session.priorForModel().isEmpty()
                    && DirectVideoPracticeLoop.actorMaterial(session).isEmpty()) {
                return fixedOpening();
            }

            // 준비가 끝난 뒤 실패한 답은 다시 보낼 때 같은 영상을 쓸 수 있다.
            boolean keepVideo = false;
            try {
                CoachResult rejected = prepareMedia();
                if (rejected != null) return rejected;
                keepVideo = true;
                trace.videoNanos = System.nanoTime();
                CoachResult result = generate(stream);
                keepVideo = "continue".equals(result.reply().status());
                return result;
            } catch (Exception failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                failures.report(failure, media.inspecting ? FailureKind.UNEXPECTED : FailureKind.EXTERNAL,
                        new FailureContext(media.inspecting ? "DirectVideoCoach.inspect" : "DirectVideoCoach.turn", operationId));
                recordCall("", failure.getClass().getSimpleName());
                throw new CoachReplyUnavailable();
            } finally {
                release(keepVideo);
            }
        }

        private boolean video() {
            return !talk && !listen;
        }

        private CoachResult close() {
            String closing = fixedClosing(language, talk, listen);
            videoCache.forget(session.practiceSessionId());
            ObjectNode state = nextState(session);
            String status = purposeTurn != null ? PurposeLoop.status(purposeTurn, "") : branch.status("");
            DirectVideoPracticeLoop.remember(state, new CoachReplyText.Parsed("", status, closing));
            String reason = "actor_finished";
            if (purposeTurn != null) {
                PurposeLoop.remember(state, purposeTurn, PurposeLoop.extract(""), korean);
            } else if (!actorFinished && branch.classified().kind() != PracticeLoopRouter.Kind.STOP) {
                boolean ceiling = turnBudget || branch.before().budget().wrapsAt(branch.before().reply());
                reason = ceiling ? "turn_budget" : "interrupted";
            }
            return CoachTurns.result(session, actorText, closing, state, reason);
        }

        private CoachResult reject(String reason, String message) {
            ObjectNode state = nextState(session);
            if ("silent_audio".equals(reason)) DirectVideoPracticeLoop.markInputIssue(state, reason);
            else DirectVideoPracticeLoop.markNotActing(state, reason);
            return CoachTurns.result(session, actorText, message, state, "interrupted");
        }

        private CoachResult fixedOpening() {
            String written = PurposeLoop.fixedOpening(purpose);
            var parsed = CoachReplyText.parse(written);
            ObjectNode state = nextState(session);
            DirectVideoPracticeLoop.remember(state, parsed);
            PurposeLoop.rememberOpening(state, purpose, PurposeLoop.extract(written), parsed.design(), true);
            return CoachTurns.result(session, actorText, parsed.message(), state, null);
        }

        /** 말로 시작한 대화에는 파일이 없다. 리딩은 매번 대본을 읽고, 재사용할 수 없을 때만 녹음을 잇는다. */
        private CoachResult prepareMedia() throws InterruptedException {
            if (talk) return null;
            if (listen) {
                media.reading = readingAudio.prepare(session.userId(), session.practiceSessionId(), false);
                if (media.reading == null) throw new IllegalStateException("reading audio is unavailable");
                media.key = new CoachVideoCache.Key(session.practiceSessionId(), "reading-voice:" + media.reading.sourceKey(), null);
                if (!reuse()) {
                    String mimeType = media.reading.mimeType();
                    var joined = readingAudio.prepare(session.userId(), session.practiceSessionId(), true);
                    if (joined == null || joined.audio() == null) throw new IllegalStateException("reading audio is unavailable");
                    media.reading = joined;
                    media.local = joined.audio();
                    upload(mimeType, null);
                }
                return null;
            }

            // 내려놓기 답에 영상을 붙이면 Gemini 가 글을 내기 전 생각에 빠져 15~20초 걸렸다(SOMA-780, 운영 10회 중 6회).
            media.omitted = branch != null && PracticeLoopRouter.LET_GO.equals(branch.doing());
            var source = videos.find(session.userId(), session.practiceSessionId());
            if (source == null) {
                if (first) throw new IllegalStateException("owned video is unavailable");
                // 배우가 지우기로 한 영상은 대화가 닫히거나 하루가 지나면 없다. 다시 열었거나 열려 있던 대화는 글만으로 이어 간다.
                media.omitted = true;
                return null;
            }
            media.faceMosaic = source.faceMosaic();
            media.key = new CoachVideoCache.Key(session.practiceSessionId(),
                    media.faceMosaic ? CoachVideoCache.faceMosaicSource(source.objectKey()) : source.objectKey(), source.etag());
            if (!first) {
                media.budgetSpent = videoCache.spentTokens(media.key);
                if (!media.omitted) {
                    media.budgetOmitted = options.videoTokenBudget() > 0 && media.budgetSpent >= options.videoTokenBudget();
                    media.omitted = media.budgetOmitted
                            || options.freeVideoFirstOnly() && !videoCache.sourceChanged(media.key) && pro.free();
                }
            }
            if (media.omitted || reuse()) return null;

            var prepared = first ? claimWarm(source) : null;
            if (prepared != null && prepared.video() != null) {
                media.uploaded = prepared.video();
                media.reused = true;
                return null;
            }
            var inspection = prepared == null ? null : prepared.inspection();
            String mimeType = source.mimeType();
            // 미리 검사에서 거절된 영상은 내려받지 않는다. 사본이 필요 없었던 원본은 원래 형식으로 보낸다.
            boolean blocked = inspection != null && (inspection.unusableAudio() || inspection.emptyInput());
            if (!blocked) {
                media.local = uploads.download(source.objectKey(), source.etag(), null, "coach-original-");
                if (media.faceMosaic) {
                    Path original = media.local;
                    media.local = masked(original);
                    if (!media.local.equals(original)) mimeType = "video/mp4";
                }
            }
            if (first && inspection == null) {
                media.inspecting = true;
                inspection = model.inspect(media.local);
                media.inspecting = false;
            }
            if (inspection != null && inspection.unusableAudio()) {
                return reject("silent_audio", DirectVideoPracticeLoop.audioUnavailableMessage(language));
            }
            if (inspection != null && inspection.emptyInput()) {
                return reject("empty_input", DirectVideoPracticeLoop.notActingMessage(language));
            }
            upload(mimeType, inspection);
            return null;
        }

        private void upload(String mimeType, DirectVideoModel.InputInspection inspection) throws InterruptedException {
            media.uploaded = uploads.upload(media.local, mimeType, inspection, videoCache.label(media.key), new CoachVideoUpload.Timing("turn"));
        }

        private boolean reuse() {
            var remembered = first ? videoCache.kept(media.key) : videoCache.take(media.key);
            if (remembered == null) return false;
            try {
                if (model.ready(remembered)) {
                    media.uploaded = remembered;
                    media.reused = true;
                    return true;
                }
            } catch (RuntimeException gone) {
                // 만료되거나 지워진 파일은 다시 올린다.
            }
            videoCache.forget(session.practiceSessionId());
            return false;
        }

        /** 미리 준비가 늦어지면 같은 원본을 한 번 더 올려 먼저 끝난 쪽을 쓴다. 얼굴 가리기는 겹쳐 하지 않는다. */
        private CoachVideoCache.Prepared claimWarm(CoachVideoSource.Video source) {
            long started = System.nanoTime();
            String label = videoCache.label(media.key);
            var prepared = videoCache.claimWarm(media.key, CoachVideoCache.WARM_WAIT, CoachVideoCache.HEDGE_AFTER,
                    media.faceMosaic ? null : () -> {
                        var timing = new CoachVideoUpload.Timing("hedge");
                        Path file = uploads.download(source.objectKey(), source.etag(), null, "coach-hedge-");
                        timing.downloaded();
                        return uploads.prepare(file, source.mimeType(), label, timing);
                    });
            media.warmWaitNanos = System.nanoTime() - started;
            return prepared;
        }

        /** 대화 상태와 모델 기록은 한 번만 만든다. 분류를 거친 답장에는 지난 상태 칸을 붙이지 않는다. */
        private CoachResult generate(CoachStream stream) {
            String material = DirectVideoPracticeLoop.actorMaterial(session);
            String actorWords = session.turns().stream().filter(turn -> !turn.byCoach()).map(CoachTurnSnapshot::text)
                    .collect(Collectors.joining("\n")) + "\n" + (actorText == null ? "" : actorText);
            String written = material + "\n" + actorWords;
            ObjectNode state = nextState(session);
            trace.layerArm = layerOneArm(session, pro);
            String layer = layerOneBlock(session, state, trace.layerArm);
            trace.layerUsed = !layer.isEmpty();
            trace.layerWait = video() && !trace.layerUsed && CoachLayerOne.on(trace.layerArm);
            if (!persona.isEmpty()) DirectVideoPracticeLoop.rememberPersona(state, persona.id());
            if (purpose == null) {
                DirectVideoPracticeLoop.rememberCoachModel(state, arm);
                DirectVideoPracticeLoop.rememberFlow(state, "a"); // 끝난 비교의 관리자 지표
            }
            DirectVideoDialogueEvidence.discardUngroundedDesign(media.uploaded, state, written);
            trace.route = purpose == null ? "practice_loop" : "purpose:" + (talk ? "talk:" : "") + purpose.id;
            if (branch != null) trace.route += ":" + branch.doing();
            if (purposeTurn != null) {
                trace.route += ":" + purposeTurn.doing();
                PurposeLoop.rememberAnswer(state, purposeTurn.answeredStep(), actorText);
            }
            var history = DirectVideoPracticeLoop.history(session.turns(), state, actorText, !followUp);

            // 이어 찍기는 지난 맥락을 뺀 받아쓰기를 먼저 시작한다. 그 사이 두 첫 질문을 준비한다.
            PriorContext prior = session.priorForModel();
            var video = media.uploaded;
            String continuation = null;
            CompletableFuture<String> heard = null;
            if (purpose == null && branch == null && prior.earlierConversation() != null && !prior.previousLines().isEmpty()
                    && !Boolean.FALSE.equals(media.uploaded.hasAudioTrack())) {
                continuation = DirectVideoPrompts.continuation(prior, language);
                heard = sideCall(() -> model.reply(video, List.of(), ContinuedTake.heardLinesPrompt()));
            }

            // 캐시 경계(SOMA-1063) 앞에는 회차 동안 다시 계산해도 같은 값만 둔다. 하나라도 바뀌면 캐시가 깨져 입력 비용이 는다.
            // 뒤늦게 도착할 수 있는 관찰, 답마다 다시 읽는 대본, 이번 과제는 뒤에 둔다.
            Task task = task(prior, state);
            String fixed = CoachPrompt.actorProfileBlock(session.actorProfile())
                    + CoachPrompt.priorContextBlock(prior.withoutCoachGuesses())
                    + (talk ? "" : proMemoryBlock(session, pro, state)) + material + task.prefix();
            String current = layer + (trace.layerWait ? LAYER1_WAIT : "")
                    + (listen ? media.reading.material() + "\n\n" : "") + task.text();
            String prompt = DirectVideoPrompts.withAudioFacts(DirectVideoPrompts.withFaceMosaicFact(
                    fixed + (options.stablePrefix() ? DirectVideoModel.TURN_BOUNDARY : "") + current, media.faceMosaic), media.uploaded);
            if (talk) history.addFirst(new DirectVideoModel.Message("user", PurposeLoop.talkOpening(purpose)));
            trace.input = loggedInput(prompt, history, session);

            String continuedPrompt = continuation == null ? null : prompt + continuation;
            CompletableFuture<String> alternative = null;
            if (continuedPrompt != null) {
                var copy = List.copyOf(history);
                alternative = sideCall(() -> speaker.reply(video, copy, continuedPrompt));
            }
            trace.streaming = stream != null && alternative == null && !freeLast()
                    && (media.uploaded == null || !Boolean.FALSE.equals(media.uploaded.hasAudioTrack()));
            VisibleCoachText visible = trace.streaming ? new VisibleCoachText(first, language, stream::delta) : null;
            // 답장만 생각을 최소로 쓴다. LOW 에서는 가끔 생각이 길어져 빈 답과 재시도로 20~28초 걸렸다(SOMA-780).
            trace.reply = trace.reply.sibling(!first);
            Answer answer = write(history, prompt, visible);
            if (heard != null) {
                var heardLines = ContinuedTake.parseHeardLines(awaitSide(heard));
                ContinuedTake.remember(state, heardLines);
                String other = ContinuedTake.sameScene(prior.previousLines(), heardLines) ? awaitSide(alternative) : null;
                if (other == null) alternative.cancel(true);
                Answer candidate = new Answer(other);
                if (!candidate.empty() && !candidate.broken(language)) {
                    answer = candidate;
                    prompt = continuedPrompt;
                    trace.input = loggedInput(prompt, history, session);
                }
            }
            if (answer.raw() == null || answer.raw().isBlank()) throw new IllegalStateException("empty video coaching reply");
            DirectVideoDialogueEvidence.requireGrounded(media.uploaded, answer.raw(), written);
            if (!trace.streaming && CoachReplyText.hasTimestamp(answer.parsed().message())) {
                answer = retryTimestamp(answer, history, prompt, written);
            }
            return finish(state, answer, prompt.equals(continuedPrompt), actorWords, written);
        }

        private Task task(PriorContext prior, ObjectNode state) {
            if (purpose != null) {
                if (purposeTurn == null) {
                    String text = PurposeLoop.firstPrompt(purpose, language);
                    trace.template = new LlmPrompt("coach.purpose." + (talk ? "talk." : "") + purpose.id,
                            language == null ? text : PurposeLoop.firstPrompt(purpose, null));
                    return new Task("", text);
                }
                String rules = PurposeLoop.turnPrompt(purpose);
                String text = rules + "\n\n" + PurposeLoop.instruction(purposeTurn, state, actorText, language);
                trace.template = new LlmPrompt(talk ? "coach.purpose.talk.turn" : listen ? "coach.purpose.reading.turn"
                        : "coach.purpose.turn", rules);
                return new Task("", text);
            }

            ActorCoaching custom = korean ? coaching : null;
            String ending = AnswerExamples.INSTRUCTION + personaBlock(persona);
            if (branch == null) {
                String firstTask = DirectVideoPrompts.practiceLoop(session.practiceSessionId(), language);
                if (custom != null) firstTask = custom.withoutNeverSay(custom.firstTask(firstTask));
                String text = firstTask + ending + DirectVideoPrompts.rejectedBlock(prior, language);
                // 관측 기록에는 칸 순서를 섞기 전 템플릿을 쓴다.
                trace.template = korean ? new LlmPrompt("coach.practice-loop", DirectVideoPrompts.practiceLoop())
                        : new LlmPrompt("coach.practice-loop.en", DirectVideoPrompts.practiceLoopEnglish());
                return new Task("", text);
            }

            String step = DirectVideoPrompts.practiceLoopTask(branch.doing(), language);
            if (custom != null) step = custom.stepTask(branch.doing(), step);
            String rules = DirectVideoPrompts.practiceLoopTurn(language) + "\n\n";
            // 공통 지시를 고쳐 쓰지 않는 무료 배우의 영상 없는 답장만 앞으로 옮긴다.
            boolean move = options.staticRulesInPrefix() && options.stablePrefix() && media.uploaded == null
                    && custom == null && pro.free();
            String common = (move ? "" : rules) + branch.instruction(language, step);
            if (custom != null) common = custom.turnTask(custom.withoutNeverSay(common));
            trace.template = korean ? new LlmPrompt("coach.practice-loop.turn", DirectVideoPrompts.practiceLoopTurn())
                    : new LlmPrompt("coach.practice-loop.turn.en", DirectVideoPrompts.practiceLoopTurnEnglish());
            String prefix = move ? rules : "";
            String text = common + ending;
            return persona.isEmpty() ? new Task(prefix, text)
                    : new Task(DirectVideoPrompts.withoutHowAbout(prefix), DirectVideoPrompts.withoutHowAbout(text));
        }

        /** 두 호출은 기본 답과 비용만 공유한다. 하나가 실패해도 기본 답은 그대로 쓴다. */
        private CompletableFuture<String> sideCall(Supplier<String> call) {
            ReplyTrace side = trace.reply.sibling(false);
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return orNull(side, call);
                } catch (RuntimeException failed) {
                    return null;
                }
            }, SIDE_CALLS);
        }

        private boolean freeLast() {
            return branch != null && branch.before().freeLast();
        }

        /** 빈 답 → 깨진 글 → 비교 모델 실패 순. 빈 답의 세 번째 시도는 스트리밍 요청이어도 한 번에 받는다. */
        private Answer write(List<DirectVideoModel.Message> history, String prompt, VisibleCoachText visible) {
            var video = media.uploaded;
            java.util.function.BiFunction<DirectVideoModel, String, Answer> ask = (who, instruction) -> new Answer(visible == null
                    ? replyOrNull(who, video, history, instruction, trace.reply)
                    : streamOrNull(who, video, history, instruction, visible, trace.reply));
            Answer answer = ask.apply(speaker, prompt);
            if (answer.empty()) {
                trace.emptyRetry = true;
                String retry = prompt + "\n\n" + DirectVideoPracticeLoop.emptyRetryNote(language);
                answer = ask.apply(speaker, retry);
                if (Duration.between(trace.started, Instant.now()).compareTo(LIGHT_RETRY_BUDGET) < 0 && answer.empty()) {
                    trace.lightRetry = true;
                    answer = new Answer(orNull(trace.reply, () -> speaker.replyLight(video, history, retry)));
                }
            }
            if (answer.broken(language)) {
                trace.brokenRetry = true;
                answer = ask.apply(speaker, prompt + "\n\n" + DirectVideoPracticeLoop.brokenRetryNote(language));
                if (answer.broken(language)) answer = new Answer(null);
            }
            // 비교 모델은 같은 입력에서 빈 답이 몰려 나온 적이 있다(SOMA-657). 오류 화면보다 몇 초 더 기다리는 편이 낫다.
            if (speaker != model && answer.empty()) {
                trace.modelFallback = true;
                answer = ask.apply(model, prompt);
                if (answer.broken(language)) answer = new Answer(null);
            }
            return answer;
        }

        private Answer retryTimestamp(Answer original, List<DirectVideoModel.Message> history, String prompt, String written) {
            trace.timeRetry = true;
            var again = new Answer(replyOrNull(speaker, media.uploaded, history,
                    prompt + "\n\n" + DirectVideoPracticeLoop.timestampRetryNote(language), trace.reply));
            if (again.empty()) return original;
            try {
                DirectVideoDialogueEvidence.requireGrounded(media.uploaded, again.raw(), written);
                return again;
            } catch (IllegalStateException ungrounded) {
                return original; // 처음 답에서 시간만 걷어낸다.
            }
        }

        /** 서버가 정한 상태와 화면에 보일 글을 구분한다. 비용 기록은 다음 상태를 확정하기 전에 한다. */
        private CoachResult finish(ObjectNode state, Answer answer, boolean continued, String actorWords, String written) {
            var parsed = answer.parsed();
            var output = purpose == null ? null : PurposeLoop.extract(answer.raw());
            boolean wrap = purposeTurn != null && purposeTurn.wrap();
            String take = "";
            if (followUp) {
                if (wrap || branch != null) {
                    take = CoachReplyText.nextTake(answer.raw());
                    if (take.isBlank()) take = CoachReplyText.actionLine(parsed.message());
                    if (listen) take = CoachReplyText.readingTake(take, media.reading.material());
                }
                String status = branch == null ? PurposeLoop.status(purposeTurn, take) : branch.statusForReply(take);
                DirectVideoDialogueEvidence.requireGrounded(media.uploaded, "<상태>\n" + status + "\n</상태>", written);
                parsed = new CoachReplyText.Parsed("", status, parsed.message());
            }

            boolean cut = video() && first && DirectVideoPracticeLoop.notActing(parsed);
            String shown = cut ? DirectVideoPracticeLoop.notActingMessage(language) : CoachReplyText.withoutPlaceholders(parsed.message());
            if (!trace.streaming) shown = trim(shown, cut, continued);
            if (shown.isBlank()) throw new IllegalStateException("empty video coaching reply");
            if (!video()) shown = checkQuotes(shown, actorWords);
            if (!cut) shown = polish(shown, actorWords, written);
            ReplyLength length = replyLength(continued);
            trace.repliedNanos = System.nanoTime();
            if (!cut && !trace.streaming) shown = shorten(shown, length, written);
            recordCall(answer.raw(), null);

            DirectVideoPracticeLoop.remember(state, parsed);
            if (purpose != null && !cut) {
                if (purposeTurn == null) PurposeLoop.rememberOpening(state, purpose, output, parsed.design(), korean);
                else PurposeLoop.remember(state, purposeTurn, output, take, korean);
            }
            if (cut) DirectVideoPracticeLoop.markNotActing(state, "model");
            if (purpose == null) AnswerExamples.remember(state, cut ? List.of() : AnswerExamples.forReply(answer.raw(), shown));
            String endReason = actorFinished ? "actor_finished" : turnBudget ? "turn_budget"
                    : cut || DirectVideoPracticeLoop.finished(parsed) || wrap ? "interrupted" : null;
            return CoachTurns.result(session, actorText, shown, state, endReason);
        }

        private String trim(String text, boolean cut, boolean continued) {
            if (!cut && !continued && first && (purpose == null || !PurposeLoop.keepsWholeOpening(purpose))) {
                text = CoachReplyText.onlyFirstQuestion(text);
            }
            if (followUp) {
                boolean last = branch != null ? branch.doing().startsWith(PracticeLoopRouter.WRAP_UP) || branch.closeNext()
                        : purposeTurn.wrap() || PurposeLoop.asksNothing(purpose);
                text = last ? CoachReplyText.withoutQuestions(text) : CoachReplyText.firstQuestionOnly(text);
                text = CoachReplyText.withoutEcho(text, actorText);
            }
            if (branch != null) {
                if (PracticeLoopRouter.WRAP_UP.equals(branch.doing()) && !branch.actorFoundAlternative()) {
                    text = CoachReplyText.withoutAgreement(text);
                }
                if (!agreeable(branch.classified().kind())) text = CoachReplyText.withoutAgreement(text);
            }
            trace.timeStripped = CoachReplyText.hasTimestamp(text);
            return trace.timeStripped ? CoachReplyText.stripTimestamps(text) : text;
        }

        /** 리딩은 대본, 말로 하는 코칭은 직접 지어 준 연습 대사만 배우 말 외의 근거로 인정한다. */
        private String checkQuotes(String text, String actorWords) {
            String evidence = actorWords;
            if (listen) {
                evidence = media.reading.material() + "\n" + actorWords;
            } else if (purposeTurn != null && purposeTurn.direct()) {
                var practice = CoachReplyText.practiceLines(text);
                if (!practice.isEmpty()) evidence += "\n" + String.join("\n", practice);
            }
            text = CoachReplyText.withoutPromises(CoachReplyText.withoutUngroundedQuotes(text, evidence));
            if (listen && purposeTurn != null && purposeTurn.wrap()) return CoachReplyText.withoutPlainTail(text);
            return talk && PurposeRouter.answersAfterWrap(purposeTurn) ? CoachReplyText.withoutQuestions(text) : text;
        }

        /** 비유나 되풀이가 있으면 한 번 다듬고, 고치지 못하면 되풀이한 질문만 뗀다. */
        private String polish(String text, String actorWords, String written) {
            var figures = CoachReplyText.metaphors(text, actorWords);
            String repeated = CoachReplyText.repeatedQuestion(text, earlier);
            var said = CoachReplyText.repeatedLines(text, earlier);
            if (figures.isEmpty() && repeated.isEmpty() && said.isEmpty()) return text;
            trace.polished = 1;
            var notes = new StringBuilder();
            if (!figures.isEmpty()) notes.append("\n- 고칠 비유: ").append(String.join(", ", figures));
            if (!said.isEmpty()) notes.append("\n- 바로 앞에서 이미 한 말(그대로 되풀이하지 않는다): ").append(String.join(" / ", said));
            if (!repeated.isEmpty() || !said.isEmpty()) {
                if (!repeated.isEmpty()) notes.append("\n- 이미 한 질문: ").append(repeated);
                // 바꾼 질문이 배우가 이미 아니라고 한 해석으로 돌아가지 않게 배우의 최근 말을 준다(2026-10-21 재생: "줄려고 하면 안돼" 뒤에 "설득하려면"으로 바꿨다).
                var lines = actorWords.strip().lines().filter(l -> !l.isBlank()).toList();
                String recent = String.join(" / ", lines.subList(Math.max(0, lines.size() - 3), lines.size()));
                if (!recent.isBlank()) notes.append("\n- 배우가 최근에 한 말(바꾼 질문이 이 말과 어긋나거나 배우가 아니라고 한 해석으로 돌아가지 않게 한다): ").append(recent);
            }
            String edited = lightEdit(text, DirectVideoPrompts.practiceLoopPolish(language) + notes, "polish", written,
                    better -> CoachReplyText.metaphors(better, actorWords).isEmpty()
                            && CoachReplyText.repeatedQuestion(better, earlier).isEmpty()
                            && CoachReplyText.repeatedLines(better, earlier).isEmpty());
            if (edited == null) return repeated.isEmpty() ? text : CoachReplyText.withoutQuestions(text);
            boolean closing = branch != null && (PracticeLoopRouter.WRAP_UP.equals(branch.doing()) || branch.closeNext())
                    && !PracticeLoopRouter.LET_GO.equals(branch.doing());
            return closing ? CoachReplyText.withoutQuestions(edited) : CoachReplyText.firstQuestionOnly(edited);
        }

        private ReplyLength replyLength(boolean continued) {
            ReplyLength asked = purpose != null ? PurposeLoop.replyLength(purpose, purposeTurn)
                    : branch != null ? branch.replyLength()
                    : continued ? ReplyLength.in(DirectVideoPrompts.continueTask()) : ReplyLength.SHORT;
            return asked.longer(persona.replyLength());
        }

        private String shorten(String text, ReplyLength length, String written) {
            while (trace.shortened < 2) {
                int before = CoachReplyText.displayLength(text);
                if (before <= length.limit()) break;
                String instructions = DirectVideoPrompts.practiceLoopShorten(length.target(), language) + persona.shortenNote();
                String shorter = lightEdit(text, instructions, "shorten", written, edit -> CoachReplyText.displayLength(edit) < before);
                trace.shortened++;
                if (shorter == null) break;
                text = shorter;
            }
            // 줄이기가 인정 말이나 질문을 다시 붙일 수 있어 마지막에 걷어낸다.
            if (freeLast()) return CoachReplyText.withoutQuestions(CoachReplyText.withoutRepeatedAgreement(text, earlier));
            return text;
        }

        private String lightEdit(String text, String instructions, String name, String written,
                java.util.function.Predicate<String> accept) {
            // 코치 말로 보이지 않는 글은 고치지 않는다. 고치면 엉뚱한 글이 그럴듯한 한국어 한 줄이 되어 버린다.
            if (CoachReplyText.looksBroken(text, language)) return null;
            try {
                String raw = trace.reply.sibling(false).run(() -> model.replyLight(null, List.of(new DirectVideoModel.Message("user", text)),
                        instructions));
                if (raw == null || raw.isBlank()) return null;
                String edited = CoachReplyText.parse(raw).message();
                if (CoachReplyText.hasTimestamp(edited)) edited = CoachReplyText.stripTimestamps(edited);
                if (edited.isBlank() || CoachReplyText.looksBroken(edited, language) || !accept.test(edited)) return null;
                DirectVideoDialogueEvidence.requireGrounded(media.uploaded, edited, written);
                return edited;
            } catch (IllegalStateException | IllegalArgumentException rejected) {
                return null;
            } catch (RuntimeException failure) {
                if (Thread.currentThread().isInterrupted()) throw failure;
                failures.report(failure, FailureKind.EXTERNAL, new FailureContext("DirectVideoCoach." + name, operationId));
                return null;
            }
        }

        /** 성공과 실패 모두 그때까지 쓴 토큰을 회차 예산과 모델별 비용에 반영한다. */
        private void recordCall(String message, String error) {
            ReplyTrace reply = trace.reply;
            if (video() && media.key != null) {
                media.budgetSpent = videoCache.spend(media.key, weightedInput(reply.tokens(speaker.model())), first);
            }
            String modelName = speaker.model();
            String output = error == null ? CoachPrompt.withoutActorName(message, session.actorProfile()) : "";
            var tokens = reply.tokens(speaker.model());
            Duration took = Duration.between(trace.started, Instant.now());
            long classifyMs = millis(trace.startedNanos, trace.classifiedNanos);
            long videoMs = millis(trace.classifiedNanos, trace.videoNanos);
            long waitMs = media.warmWaitNanos / 1_000_000;
            long replyMs = millis(trace.videoNanos, trace.repliedNanos);
            var metadata = LlmCall.metadata("transport", "gemini_direct_video", "route", trace.route,
                    "coach_model_arm", arm, "video_omitted", Boolean.toString(media.omitted),
                    "video_budget_omitted", Boolean.toString(media.budgetOmitted),
                    "video_budget_tokens", Long.toString(media.budgetSpent), "thinking", reply.thinking(),
                    "thoughts_tokens", Integer.toString(reply.thoughtsTokens()),
                    "candidates_tokens", Integer.toString(reply.candidatesTokens()),
                    "other_model_tokens", reply.otherModels(speaker.model()));
            if (error == null) {
                metadata.putAll(LlmCall.metadata(
                        "route_fallback", Boolean.toString(branch != null && "fallback".equals(branch.classified().by())),
                        "timestamp_retry", Boolean.toString(trace.timeRetry), "timestamp_stripped", Boolean.toString(trace.timeStripped),
                        "shorten_calls", Integer.toString(trace.shortened), "polish_calls", Integer.toString(trace.polished),
                        "empty_retry", Boolean.toString(trace.emptyRetry), "light_retry", Boolean.toString(trace.lightRetry),
                        "broken_retry", Boolean.toString(trace.brokenRetry), "model_fallback", Boolean.toString(trace.modelFallback),
                        "persona", persona.id(), "layer1_arm", trace.layerArm, "layer1_used", Boolean.toString(trace.layerUsed),
                        "layer1_wait", Boolean.toString(trace.layerWait), "stream", Boolean.toString(trace.streaming),
                        "video_reused", Boolean.toString(media.reused), "classify_ms", Long.toString(classifyMs),
                        "video_ms", Long.toString(videoMs), "warm_wait_ms", Long.toString(waitMs),
                        "reply_ms", Long.toString(replyMs), "shorten_ms", Long.toString(millis(trace.repliedNanos, System.nanoTime()))));
            }
            telemetry.record(new LlmCall(LlmStep.COACH_TURN, session.practiceSessionId(), session.userId(), modelName,
                    trace.input, output, tokens, trace.started, took, error, metadata, trace.template, null));
            long totalMs = millis(trace.startedNanos, System.nanoTime());
            if (error == null) {
                LOG.info("coach turn timing practice={} first={} arm={} stream={} video_reused={} total_ms={} classify_ms={} "
                                + "video_ms={} warm_wait_ms={} reply_ms={} shorten_calls={} empty_retry={} video_omitted={} thinking={} "
                                + "thoughts_tokens={} candidates_tokens={}",
                        shortId(session.practiceSessionId()), first, arm, trace.streaming, media.reused, totalMs, classifyMs,
                        videoMs, waitMs, replyMs, trace.shortened, trace.emptyRetry, media.omitted, reply.thinking(),
                        reply.thoughtsTokens(), reply.candidatesTokens());
            } else {
                LOG.info("coach turn timing practice={} first={} arm={} failed={} total_ms={} classify_ms={} video_ms={} warm_wait_ms={} video_omitted={} thinking={} thoughts_tokens={}",
                        shortId(session.practiceSessionId()), first, arm, error, totalMs, classifyMs, videoMs, waitMs,
                        media.omitted, reply.thinking(), reply.thoughtsTokens());
            }
        }

        private void release(boolean keepVideo) {
            if (media.uploaded != null && keepVideo && videoCache.enabled()) {
                videoCache.keep(media.key, media.uploaded);
            } else if (media.uploaded == null && media.omitted && !keepVideo) {
                // 영상 없이 쓴 답으로 대화가 닫혔다 — 기억해 둔 영상을 지운다.
                videoCache.forget(session.practiceSessionId());
            } else if (media.uploaded != null) {
                // 대화가 닫혔거나 영상 준비가 실패했다 — 기억한 영상과 이번 영상을 지운다.
                DirectVideoModel.Video forgotten = videoCache.forget(session.practiceSessionId());
                if (!CoachVideoCache.same(forgotten, media.uploaded)) {
                    try { model.delete(media.uploaded); }
                    catch (RuntimeException failure) {
                        failures.report(failure, FailureKind.EXTERNAL, new FailureContext("DirectVideoCoach.delete", operationId));
                    }
                }
            }
            if (media.local != null) {
                try { Files.deleteIfExists(media.local); }
                catch (java.io.IOException failure) {
                    failures.report(failure, new FailureContext("DirectVideoCoach.tempCleanup", operationId));
                }
            }
        }

        /** 목적별 코칭의 이번 응답(SOMA-719). 버튼을 그대로 눌렀으면 분류 AI를 부르지 않는다. */
        private PurposeRouter.Turn purposeReply(ReplyBudget budget) {
            if (actorFinished) return PurposeRouter.ended(purpose, PurposeLoop.history(session.coachingState()));
            String pressed = PurposeLoop.pressed(session.coachingState(), actorText);
            PracticeLoopRouter.Classified classified = pressed == null ? classify(session, actorText, operationId) : null;
            return PurposeRouter.decide(purpose, PurposeLoop.history(session.coachingState()), actorText, pressed, classified, earlier.size(), budget);
        }

        private Branch practiceReply(ReplyBudget budget) {
            var loopState = session.coachingState() == null ? null : session.coachingState().path(DirectVideoPracticeLoop.STATE_KEY);
            LoopHistory history = DirectVideoPracticeLoop.history(loopState);
            int coachTurns = earlier.size();
            var before = PracticeLoopRouter.before(history, coachTurns, budget);
            var classified = PracticeLoopRouter.unsureAfterWrap(
                    PracticeLoopRouter.forRouting(classify(session, actorText, operationId), before), before, actorText);
            String design = loopState == null ? "" : LenientJson.asText(loopState.path("design"), "");
            int stayed = PracticeLoopRouter.stayed(history, coachTurns);
            String doing = PracticeLoopRouter.doing(classified, before, history, coachTurns,
                    coaching == null ? null : coaching.maxQuestions());
            var avoid = PracticeLoopRouter.avoidAfter(before, classified.kind(), DirectVideoPracticeLoop.habit(design));
            String goal = DirectVideoPracticeLoop.goal(loopState == null ? null : loopState.path("statuses"), design);
            var answers = materials(design, PracticeLoopRouter.answers(history, coachTurns), classified, before, actorText,
                    doing, PracticeLoopRouter.latestWant(history, coachTurns), PracticeLoopRouter.lineFixed(history, coachTurns));
            var materials = withTries(withContinuity(answers, session, design, doing), doing, stayed, earlier);
            boolean closeNext = PracticeLoopRouter.closesNext(classified, before);
            return new Branch(classified, before, doing, goal, avoid, PracticeLoopRouter.statusField(design, "관찰 근거"),
                    PracticeLoopRouter.statusField(design, "대사 확인"), closeNext, actorText, materials,
                    PracticeLoopRouter.statusField(design, "근본 문제"));
        }
    }

    private record Task(String prefix, String text) { }

    /** 원문은 비용·상태 기록에 쓰고, 화면 글은 한 번만 파싱해서 재시도 여부와 표시 모두에 쓴다. */
    private record Answer(String raw, CoachReplyText.Parsed parsed) {
        Answer(String raw) {
            this(raw, CoachReplyText.parse(raw));
        }

        boolean empty() {
            return parsed.message().isBlank();
        }

        boolean broken(Locale language) {
            return raw != null && CoachReplyText.looksBroken(parsed.message(), language);
        }
    }

    /** 준비 도중 실패해도 정리해야 하는 파일과 영상 예산. */
    private static final class Media {
        /** 회차 영상 캐시의 열쇠. 말로 하는 회차는 없다. */
        CoachVideoCache.Key key;
        /** 내려받거나 이은 임시 파일. */
        Path local;
        /** 이번 답에 붙인 영상. {@code null} 이면 글만 보낸다. */
        DirectVideoModel.Video uploaded;
        /** 이 대화에서 올려 둔 영상(또는 미리 준비한 영상)을 다시 썼는지. */
        boolean reused;
        /** 영상을 뺀 답인지(할 일·회차 영상 예산·무료 배우 후속 답). */
        boolean omitted;
        /** 회차 영상 예산(SOMA-1063)을 넘겨 영상을 뺐는지. */
        boolean budgetOmitted;
        /** 이 영상으로 쓴 코치 답 입력(환산 토큰). */
        long budgetSpent;
        long warmWaitNanos;
        /** 얼굴 가리기 회차의 원본 영상인지. 지시문 맨 앞에 서버 사실 한 줄이 붙는다. */
        boolean faceMosaic;
        /** 리딩 녹음 회차의 재료(대본·줄별 시간·이은 소리). */
        CoachReadingAudio.Prepared reading;
        /** 소리·빈 화면 검사 중인지. 검사가 실패하면 바깥 의존 실패가 아니라 로컬 검사 실패로 보고한다. */
        boolean inspecting;
    }

    /**
     * 관측 기록·로그에 실을 이번 차례의 값. 단계가 채워 가고, 성공 기록과 실패 기록이 같은 곳을 읽는다.
     * 시각은 {@link System#nanoTime()} 값이고, 그 단계까지 가지 못했으면 0 이다.
     */
    private static final class TurnTrace {
        final Instant started = Instant.now();
        // 단계별 시간(SOMA-780). 느려지면 분류·영상 준비·답 쓰기·줄이기 중 어디서 걸렸는지 로그와 Langfuse 에서 바로 본다.
        final long startedNanos = System.nanoTime();
        long classifiedNanos;
        long videoNanos;
        long repliedNanos;
        /** 코치 답 호출의 생각 단계·토큰. 답 쓰기 단계부터는 그 호출의 것이다(받아 적기·다듬기·줄이기 토큰도 함께 더한다). */
        ReplyTrace reply = new ReplyTrace(false);
        String route = "";
        /** 기록에 잇는 것은 고른 과제 템플릿뿐이다. 앞에 붙는 배우 프로필·이전 맥락은 요청마다 달라 넣지 않는다. */
        LlmPrompt template;
        String input = "";
        String layerArm;
        boolean layerUsed;
        boolean layerWait;
        boolean streaming;
        boolean emptyRetry;
        boolean lightRetry;
        boolean brokenRetry;
        boolean modelFallback;
        boolean timeRetry;
        boolean timeStripped;
        int polished;
        int shortened;
    }

    /** 관측 기록에 싣는 입력: 경계 표시를 머리말로 바꾼 지시문과 대화 기록. 배우 이름은 가린다. */
    private static String loggedInput(String prompt, List<DirectVideoModel.Message> history, CoachSessionSnapshot session) {
        return CoachPrompt.withoutActorName(DirectVideoModel.readable(prompt) + "\n" + history, session.actorProfile());
    }

    /**
     * 이 대화에 붙는 개인 글의 id(SOMA-622). 저장된 id 가 있으면 그대로, 첫 응답이면 배정을 묻는다. 저장된 id 의 글이 이제
     * 없으면 다시 배정한다. 배정이 실패하면 개인 글 없이 간다 — 코칭은 멈추지 않는다.
     */
    private String personaId(CoachSessionSnapshot session, UUID operationId) {
        String stored = DirectVideoPracticeLoop.storedPersona(session.coachingState());
        if (stored.isEmpty() && !session.turns().isEmpty()) return "";
        if (CoachPersona.ACTOR_PROFILE.equals(stored) || personas.text(stored, true).isPresent()) return stored;
        try {
            String assigned = personas.assign(session);
            assigned = assigned == null ? "" : assigned.strip();
            // 자문위원 파일이 먼저다. 없는 배우는 기억 갱신이 쓴 맞춤 코칭이 있으면 그것을 같은 자리에 받는다(SOMA-795).
            if (assigned.isEmpty() && !session.priorForModel().coachingProfile().isEmpty()) {
                return CoachPersona.ACTOR_PROFILE;
            }
            return assigned;
        } catch (RuntimeException failure) {
            failures.report(failure, FailureKind.UNEXPECTED, new FailureContext("DirectVideoCoach.persona", operationId));
            return "";
        }
    }

    /** 이 배우의 이번 턴 Pro 판정. */
    TurnPro pro(CoachSessionSnapshot session) {
        return new TurnPro(coachPro, session.userId());
    }

    /**
     * 이 대화의 코치 모델 쪽(SOMA-657). 저장된 값이 있으면 그대로 쓴다. 첫 응답이면 연습 세션 id 로 정해
     * 같은 세션은 다시 시도해도 같은 쪽이 나온다. 배포 전에 시작한 대화(저장값 없음)는 기본 모델로 끝낸다.
     * Pro 전용이 켜져 있으면 첫 응답 때 Pro 는 b, 무료는 a 로 정하고 저장한다(대화 도중 구독이 바뀌어도 그대로다).
     */
    String coachArm(CoachSessionSnapshot session, TurnPro pro) {
        String stored = DirectVideoPracticeLoop.storedCoachModel(session.coachingState());
        if (!stored.isEmpty()) return stored;
        if (!session.turns().isEmpty() || models.alternateShare() <= 0 || session.practiceSessionId() == null) return "a";
        if (models.alternateProOnly()) return pro.pro() ? "b" : "a";
        return Math.floorMod(session.practiceSessionId().hashCode(), 100) < models.alternateShare() ? "b" : "a";
    }

    /** 두 시각(System.nanoTime) 사이의 밀리초. 그 단계까지 가지 못했으면(끝이 0) -1 이다. */
    static long millis(long from, long to) {
        return to == 0 ? -1 : (to - from) / 1_000_000;
    }

    /** 로그용 짧은 회차 번호(앞 8자리). */
    static String shortId(UUID id) {
        String text = String.valueOf(id);
        return text.length() > 8 ? text.substring(0, 8) : text;
    }

    /** 이어서 찍은 회차의 받아 적기·두 번째 첫 답을 돌리는 곳. 요청 스레드를 막지 않게 가상 스레드를 쓴다. */
    private static final java.util.concurrent.ExecutorService SIDE_CALLS = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
    /** 기본 첫 답이 나온 뒤 곁가지 호출을 더 기다리는 최대 시간. 넘으면 기본 첫 답을 쓴다. */
    static final long SIDE_WAIT_SECONDS = 15;

    private static String awaitSide(java.util.concurrent.Future<String> future) {
        try {
            return future.get(SIDE_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return null;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException notReady) {
            future.cancel(true);
            return null;
        }
    }

    private static String personaBlock(CoachPersona persona) {
        String text = persona.text();
        return text.isEmpty() ? "" : "\n\n" + text;
    }

    /** {@link #replyOrNull} 의 스트리밍판. 보일 글만 {@code visible} 로 흘려보낸다. */
    private static String streamOrNull(DirectVideoModel speaker, DirectVideoModel.Video video,
            List<DirectVideoModel.Message> history, String prompt, VisibleCoachText visible, ReplyTrace trace) {
        visible.restart();
        try {
            return orNull(trace, () -> speaker.replyStream(video, history, prompt, visible::accept));
        } catch (VisibleCoachText.Broken broken) {
            // 깨진 글을 끝까지 흘리지 않고 끊었다. 깨진 글을 돌려주면 부르는 쪽의 깨진 글 검사가 다시 쓰게 한다.
            return broken.text();
        }
    }

    /** 빈 답 세 번째 시도는 이 시간 안에서만 한다. 앱 요청 한도 60초(api-request.ts)보다 넉넉히 짧게 둔다. */
    static final Duration LIGHT_RETRY_BUDGET = Duration.ofSeconds(40);

    private static String replyOrNull(DirectVideoModel speaker, DirectVideoModel.Video video,
            List<DirectVideoModel.Message> history, String prompt, ReplyTrace trace) {
        return orNull(trace, () -> speaker.reply(video, history, prompt));
    }

    private static String orNull(ReplyTrace trace, Supplier<String> call) {
        try {
            String reply = trace.run(call);
            return reply == null || reply.isBlank() ? null : reply;
        } catch (EmptyReplyException empty) {
            return null;
        }
    }

    /** 배우가 "다른 피드백", "또 다른 건"처럼 앞과 다른 것을 달라고 했는지. */
    static boolean asksForAnother(String actorText) {
        return actorText != null && actorText.matches("(?s).*(다른|또 |또다른|딴).*") && actorText.strip().length() <= 30;
    }

    /** "맞아요"로 받아도 되는 배우 말(단계 질문에 답한 말·짧은 답). 반박·정정·물음·요청에는 붙이지 않는다. */
    static boolean agreeable(PracticeLoopRouter.Kind kind) {
        return switch (kind) {
            case PUSHBACK, CORRECTION, QUESTION, EVALUATION, METHOD, MISSED -> false;
            default -> true;
        };
    }

    /** 서버가 정한 이번 응답. 상태 칸과 모델에 줄 지시를 만든다. */
    private record Branch(PracticeLoopRouter.Classified classified, PracticeLoopRouter.Before before, String doing,
            String goal, List<String> avoid, String observed, String dialogue, boolean closeNext,
            String actorText, List<String> materials, String rootField) {

        /** 할 일이 시킨 길이. 답하기·짚어 주기의 긴 틀은 배우가 이유·방법·예시·설명·피드백을 달라고 했을 때만 쓴다. */
        ReplyLength replyLength() {
            boolean answering = doing.startsWith(PracticeLoopRouter.ANSWER) || doing.startsWith(PracticeLoopRouter.POINT_OUT);
            var kind = classified.kind();
            boolean asked = kind == PracticeLoopRouter.Kind.QUESTION || kind == PracticeLoopRouter.Kind.EVALUATION
                    || kind == PracticeLoopRouter.Kind.METHOD || classified.alsoAsked();
            return answering && !asked ? ReplyLength.SHORT : ReplyLength.in(DirectVideoPrompts.practiceLoopTask(doing, null));
        }

        String instruction(Locale language, String task) {
            // 쉽게 묻기는 이번에 알아낼 것(다음 단계의 목표)을 함께 준다.
            String withGoal = PracticeLoopRouter.EASY.equals(doing) ? task + "\n  이번에 알아낼 것: " + PracticeLoopRouter.easyGoal(before) : task;
            // 첫 응답이 찾은 근본 문제와 그 문제를 푸는 길을 매 턴 함께 준다.
            String root = DirectVideoPrompts.practiceLoopRoot(rootField, language);
            if (!root.isEmpty()) withGoal = withGoal + "\n\n" + root;
            // 정리 뒤 한 번 답하는 말이면 단계 질문으로 돌아가지 않는다 — 배우가 답하면 바로 닫히기 때문이다.
            // 정리 뒤 내려놓기는 마지막 말이 아니다. 배우 해석을 묻는 질문이라 "질문하지 않는다"는 마지막 말 지시를 붙이지 않는다.
            boolean lastWord = closeNext && !PracticeLoopRouter.LET_GO.equals(doing);
            String stage = lastWord ? lastWordLine(language, classified.kind())
                    : PracticeLoopRouter.stageLine(doing, before);
            // 무료 상한 마지막 응답(SOMA-1131)은 이미 정리한 뒤의 말이다. 정리에서 한 제안·인정 말을 되풀이하지 않는다.
            if (lastWord && before.freeLast()) stage = stage + freeLastWordLine(language);
            return PracticeLoopRouter.instruction(language, doing, avoid, observed, dialogue, withGoal, stage, materials);
        }

        /** 배우가 4단계에서 대안을 말했는지(재료에 찾은 대안이 들어갔는지). */
        boolean actorFoundAlternative() {
            return materials.stream().anyMatch(line -> line.startsWith("배우가 말한 찾은 대안"));
        }

        /** 정리 뒤 마지막 답은 배우가 새로 말한 해석이 있을 때만 다음 촬영을 덮어쓴다. */
        String statusForReply(String take) {
            if (PracticeLoopRouter.WRAP_UP.equals(doing)) return status(take);
            return status(closeNext ? READING_LEAD.matcher(take).replaceFirst("") : "");
        }

        private static String freeLastWordLine(Locale language) {
            boolean korean = language == null || "ko".equals(language.getLanguage());
            if (!korean) {
                return " You already wrapped up earlier in this conversation. Do not repeat a suggestion you made before or reword it,"
                        + " and do not open with an agreement you already used (\"Right, that's it.\").";
            }
            return " 이 대화에서 이미 정리했다. 앞서 코치가 한 제안을 다시 하거나 같은 뜻의 다른 말로 바꿔 하지 않는다."
                    + " 앞선 말에서 쓴 인정 말(\"맞아요, 그거예요.\")로 시작하지 않는다.";
        }

        private static String lastWordLine(Locale language, PracticeLoopRouter.Kind kind) {
            boolean korean = language == null || "ko".equals(language.getLanguage());
            boolean disagreed = kind == PracticeLoopRouter.Kind.PUSHBACK || kind == PracticeLoopRouter.Kind.CORRECTION;
            // 물음이 아니라 생각을 덧붙인 말(정리 뒤 "그저 화풀이니까 더 크게 화를 내야")이면 답이 아니라 받아 주기다.
            boolean asked = kind == PracticeLoopRouter.Kind.QUESTION || kind == PracticeLoopRouter.Kind.EVALUATION
                    || kind == PracticeLoopRouter.Kind.METHOD;
            if (!korean) {
                return "this is the last thing you say today. "
                        + (asked || disagreed ? "Answer in one or two sentences" : "Take up what the actor just said in one or two sentences")
                        + " and do not ask any question."
                        + (disagreed ? " The actor offered a different reading." : " If the actor offered a different reading of the character or a different action from your wrap-up:")
                        + " follow the actor's reading this time and do not go back to your earlier suggestion."
                        + " Write a hidden first line <다음 테이크>…</다음 테이크> with one action that follows the actor's reading, then say that action as"
                        + " \"you could try …\" and suggest checking in the next take whether it works. Do not give orders."
                        + (disagreed ? "" : " If the actor only asked something, just answer and do not write the hidden line.");
            }
            return "이번이 오늘 대화의 마지막 말이다. "
                    + (asked || disagreed ? "물은 것에 한두 문장으로 답만 하고" : "배우가 방금 한 말을 한두 문장으로 받아 주고")
                    + " 질문하지 않는다. 아래 모양 칸의 \"질문\"은 이번에는 쓰지 않는다."
                    + (disagreed ? " 배우가 정리에 다른 해석을 냈다." : " 배우가 정리와 다른 인물 해석이나 다른 행동을 냈으면(\"저는 ~한 인물이라고 봤어요\", \"~하는 게 맞다고 생각했어요\"):")
                    + " 이번에는 배우의 해석을 따른다. 앞서 코치가 한 제안이나 근본 문제로 돌아가지 않는다."
                    + " 맨 첫 줄에 숨은 줄 <다음 테이크>…</다음 테이크>를 쓰고, 안에는 배우의 해석대로 다음 테이크에서 해 볼 행동 하나를 \"~해 봐도 좋아요\"로 끝나는 한 문장으로 쓴다(노트에 남는다. \"그 해석이면\" 같은 앞말 없이 행동만)."
                    + " 그다음 줄부터 그 행동을 \"~해 봐도 좋아요\"로 말하고, 그게 장면에서 통하는지 다음 테이크에서 확인해 보자고 한다."
                    + " \"~하세요\", \"~보여 주세요\", \"~해 봐요\"처럼 시키지 않는다. 예) 그 해석이면 소리 지르며 따져 봐도 좋아요. 다음 테이크에서 통하는지 확인해 봐요."
                    + (disagreed ? "" : " 배우가 묻기만 했으면 답만 하고 숨은 줄은 쓰지 않는다.");
        }

        /** 정리하기면 숨은 줄의 다음 테이크를 남긴다 — 노트의 다음 촬영이 이것을 쓴다. */
        String status(String nextTake) {
            return PracticeLoopRouter.status(observed, dialogue, classified, before, doing, goal, avoid,
                    nextTake == null ? "" : nextTake.strip(), closeNext, actorText);
        }
    }

    /**
     * 배우가 이번 연습을 올리며 적은 말과, 같은 장면을 이어 찍은 회차의 지난 제안을 매 턴 재료로 준다.
     *
     * <p>2026-10-22 운영(일반 배우, 같은 장면 3회): 배우가 막힌 곳에 "첫 대사는 놀리면서 시작하고 싶었어"라고 적었는데
     * 첫 응답 뒤로는 재료에 없어 "혼자 추억에 젖은 듯"으로 진단했다. 아빠 장면은 세 회차 모두 "따져 묻기·몰아붙이기"로
     * 정리했고 노트 제목도 세 번 같았다. 배우가 "다시 집중됐어"라고 지난 시도의 변화를 말해도 "그것만 보여요"로 받았다.
     * 지난 제안은 첫 응답의 [이어서 하는 연습] 칸에만 있어 둘째 응답부터는 코치가 몰랐다.
     */
    static List<String> withContinuity(List<String> materials, CoachSessionSnapshot session,
            String design, String doing) {
        var lines = new ArrayList<>(materials);
        String written = session.blockageDetail();
        if (written != null && !written.isBlank()) {
            lines.add("배우가 이번 연습을 올리며 적은 것: " + written.replaceAll("\\s+", " ").strip());
            lines.add("배우가 적은 것에 이 장면에서 하려던 것(놀리기, 버티기 같은 선택)이 있으면 그건 배우의 선택이다. "
                    + "그 선택을 다른 해석으로 바꿔 문제 삼지 않고, 제안·정리는 그 선택을 살리는 쪽으로 한다");
        }
        String lastTry = continuedSuggestion(session, design);
        if (lastTry == null) return lines;
        lines.add("지난 회차 제안(배우가 이번 테이크에서 해 보려던 것): " + lastTry);
        if (PracticeLoopRouter.GAP.equals(doing)) {
            lines.add("배우가 지난 시도로 달라진 점(예: \"다시 집중됐어\", \"더 설렜어\")을 말했으면 맨 앞에 그 변화를 배우 낱말 그대로 짧게 받아 준다"
                    + "(예: 기다리니까 다시 집중됐군요.). 그 한마디를 붙이면 80자 안쪽까지 써도 된다. 지난 시도 자체나 지난 제안대로 한 모습을"
                    + " \"~만 보여요\"로 문제 삼지 않는다. 문제는 지난 시도를 하고도 남은 것으로 보여 준다");
        }
        var used = actionFamilies(lastTry);
        if (!used.isEmpty()) {
            lines.add("지난 회차에 이미 권한 행동: " + String.join(", ", used) + ". 이번 응답의 제안·정리에서는 이 말과 같은 묶음의 말을 쓰지 않는다."
                    + " 배우가 이번 대화에서 그 말을 직접 다시 꺼냈을 때만 배우 말로 쓴다");
        }
        lines.add("이번에 권하는 행동은 지난 회차 제안과 같은 행동(같은 동사, 같은 말)이면 안 된다. 지난 시도는 이미 해 봤다. "
                + "지난 시도 위에 이번 대화에서 배우가 새로 말한 바람·감정·느낌 낱말을 그대로 넣어 한 걸음 나아간 행동으로 준다"
                + "(다른 영상 예: 지난 제안 \"떠보기\" + 배우가 새로 말한 \"사실 무서워\" → 무서운 걸 들키지 않으려고 웃으며 떠봐도 좋아요)");
        return lines;
    }

    /**
     * 제안에 든 행동을 묶음 이름(낱말 보기)으로. 같은 묶음의 다른 말("몰아붙이기"·"몰아세우기")로 바꿔 되풀이하는 것을 막는다.
     * 2026-10-22 재생: 지난 제안을 다시 주지 말라는 줄만으로는 아빠 장면 6번 중 5번이 "몰아붙이기·따지기"로 돌아갔다.
     */
    private static final List<String[]> ACTION_FAMILIES = List.of(
            new String[] {"몰아붙이기(몰아붙이다·몰아세우다·쏘아붙이다·다그치다)", "몰아붙", "몰아세", "쏘아붙", "다그치", "몰아치", "밀어붙"},
            new String[] {"따지기(따지다·조목조목·캐묻다·추궁하다)", "따지", "따져", "조목조목", "캐묻", "캐물", "추궁"},
            new String[] {"빤히 보기(빤히·쳐다보다·눈을 보다)", "빤히", "쳐다보", "쳐다봐", "뚫어지게", "눈을 떼지", "눈을 안 떼"},
            new String[] {"반응 확인하기(확인하며·살피며)", "확인하며", "확인하고", "살피며", "살피고"},
            new String[] {"놀리기", "놀리", "놀려"},
            new String[] {"달래기", "달래"},
            new String[] {"매달리기(매달리다·붙잡다)", "매달리", "매달려", "붙잡"},
            new String[] {"떠보기", "떠보", "떠봐"},
            new String[] {"밀어내기", "밀어내"},
            new String[] {"하소연하기", "하소연"},
            new String[] {"설득하기", "설득"});

    static List<String> actionFamilies(String suggestion) {
        var found = new ArrayList<String>();
        if (suggestion == null) return found;
        for (String[] family : ACTION_FAMILIES) {
            for (int i = 1; i < family.length; i++) {
                if (suggestion.contains(family[i])) { found.add(family[0]); break; }
            }
        }
        return found;
    }

    /** 같은 장면을 이어 찍은 회차면 바로 앞 회차의 다음 테이크 제안. 이어 찍은 회차가 아니거나 제안이 없으면 null. */
    static String continuedSuggestion(CoachSessionSnapshot session, String design) {
        String shape = PracticeLoopRouter.statusField(design, "첫 질문 모양");
        if (shape == null || !shape.strip().startsWith("이어서")) return null;
        PriorContext prior = session.prior();
        if (prior == null || prior.sceneHistory().isEmpty()) return null;
        String last = prior.sceneHistory().getLast();
        int at = last.lastIndexOf(" — 제안: ");
        if (at < 0) return null;
        String suggestion = last.substring(at + " — 제안: ".length()).strip();
        return suggestion.isEmpty() ? null : suggestion;
    }

    /**
     * 같은 단계에 머물러 다시 물을 때, 이 단계에서 이미 한 코치 말과 이번이 몇 번째인지 준다.
     * 같은 프롬프트로 같은 질문을 되풀이하지 않게 하려는 것이다.
     */
    private static List<String> withTries(List<String> materials, String doing, int stayed, List<String> earlier) {
        var coach = earlier.stream().map(text -> text.replaceAll("\\s+", " ")).toList();
        var lines = new ArrayList<>(materials);
        // 단계를 넘기든 머물든, 앞에서 한 질문을 같은 뜻으로 다시 묻지 않게 최근 질문을 준다(2026-10-21 재생: 같은 질문 두 번 연달아).
        var asked = coach.stream().skip(Math.max(0, coach.size() - 3)).map(CoachReplyText::lastQuestion).filter(q -> !q.isEmpty()).toList();
        if (!asked.isEmpty()) lines.add("코치가 앞에서 이미 한 질문(같은 뜻으로 다시 묻지 않는다. 같은 걸 알아야 하면 다른 쪽에서 묻거나 질문 없이 끝낸다): " + String.join(" / ", asked));
        if (!PracticeLoopRouter.STAYS.contains(doing)) return lines;
        lines.add("이 단계에서 이번이 " + (stayed + 2) + "번째 응답이다. 앞의 코치 말은 배우에게 통하지 않았다. 같은 말, 같은 모양으로 다시 묻지 않는다");
        // 2026-10-21 재생: "지금 연기는 괜찮았어?", "내 실력은 어느정도야", "붙을 수 있어?"에 같은 피드백 세 문장이 네 번 그대로 나갔다.
        if (PracticeLoopRouter.POINT_OUT.equals(doing) || PracticeLoopRouter.ANSWER.equals(doing)) {
            lines.add("앞에서 한 판단·대사·제안 문장을 그대로 되풀이하지 않는다. 배우가 이번에 새로 물은 것(괜찮았는지, 실력이 어느 정도인지, 합격할 수 있는지 등)에만 맞춰 답한다. 영상으로 알 수 없는 것은 그렇다고 짧게 말한다");
        }
        for (int i = Math.max(0, coach.size() - stayed - 1); i < coach.size(); i++) lines.add("이 단계에서 이미 한 코치 말: " + coach.get(i));
        return lines;
    }

    /** 이번 응답의 재료. 관찰 메모에서 버릇·가리는 것·살아 있는 곳·인물을, 상태 칸에서 배우가 단계마다 한 말을 꺼낸다. */
    private static List<String> materials(String design, java.util.Map<String, String> answers,
            PracticeLoopRouter.Classified classified, PracticeLoopRouter.Before before, String actorText, String doing,
            String storedWant, boolean storedLineFix) {
        var lines = new ArrayList<String>();
        java.util.function.BiConsumer<String, String> add = (label, value) -> {
            if (value != null && !value.isBlank() && !value.startsWith("없음")) lines.add(label + ": " + value.strip());
        };
        // 배우가 코치가 짚은 대사를 다른 장면이라고 바로잡았으면(2026-10-13 18:59 "그건 교수 흉내 부분이야") 그 대사를 정리에 다시 쓰지 않게 뺀다.
        boolean lineFixed = storedLineFix || classified.lineFix();
        if (lineFixed) {
            lines.add("배우가 코치가 짚은 대사를 다른 장면이라고 바로잡았다. 처음 고른 확인할 대사는 쓰지 않는다. 정리에서는 이 영상에서 들린 다른 대사를 쓰거나, 마땅한 대사가 없으면 대사 없이 행동만 말한다");
        } else {
            add.accept("정리에서 확인할 대사", PracticeLoopRouter.statusField(design, "확인할 대사"));
        }
        add.accept("이 배우의 문제", PracticeLoopRouter.statusField(design, "버릇"));
        add.accept("왜 이 배우의 문제인가", PracticeLoopRouter.statusField(design, "왜 이 배우의 문제인가"));
        add.accept("버릇이 가리는 것", PracticeLoopRouter.statusField(design, "버릇이 가리는 것"));
        add.accept("다른 쪽 살아 있는 곳", PracticeLoopRouter.statusField(design, "다른 쪽 살아 있는 곳"));
        add.accept("인물", PracticeLoopRouter.statusField(design, "인물"));
        // 독백(자기 자신·그 자리에 없는 사람에게 하는 말)이면 둘째 응답부터도 "상대"를 전제로 묻지 않게 한다.
        add.accept("말 거는 대상", PracticeLoopRouter.statusField(design, "말 거는 대상"));
        var known = new java.util.LinkedHashMap<>(answers);
        String field = PracticeLoopRouter.answerField(classified, before);
        if (field != null && actorText != null) known.put(field, actorText.strip()); // 방금 답한 단계 답도 재료로
        known.forEach((label, value) -> add.accept("배우가 말한 " + label, value));
        // 배우가 바람을 새로 말하거나 고쳐 말했으면 첫 답보다 이 말이 기준이다. 4단계에서는 행동이 아니라서 단계 답으로 남지 않던 말이다.
        String want = classified.want() && actorText != null && !actorText.isBlank() ? actorText : storedWant;
        if (want != null && !want.isBlank()) {
            add.accept("배우가 가장 나중에 말한 바람", want.replaceAll("\\s+", " "));
            lines.add("바람은 첫 답보다 이 말이 기준이다. 바람을 다시 짐작해 묻지 않는다. 제안·정리의 행동은 이 바람을 얻는 쪽으로, 배우 낱말 그대로 잇는다. \"위로\"를 \"설득\"처럼 코치 낱말로 바꾸거나, 받고 싶은 쪽(상대가 나를 달래 주기)을 하는 쪽(상대를 달래기)으로 뒤집지 않는다. 코치가 앞서 질문이나 보기로 꺼낸 낱말은 배우 말이 아니다");
            // 2026-10-14 재생: 바람이 이미 있는데도 답 제안이 "저는 ~로 봤어요. 맞아요?"로 바람을 다시 짐작했다(할 일 파일의 모양이 이겼다).
            if (PracticeLoopRouter.PROPOSE.equals(doing)) {
                lines.add("이번 제안은 위 할 일의 모양·좋은 예보다 이 줄이 먼저다. 바람은 이미 나왔으니 \"저는 ~로 봤어요\"로 바람을 짐작하지 않는다. 그 바람을 배우 낱말 그대로 앞에 두고, 그걸 얻으려고 상대에게 해 볼 행동 하나를 제안한 뒤 \"어때요?\"로 묻는다. 모양: \"〈배우의 바람〉이면, 〈이 장면에서 상대에게 하는 행동〉해 봐도 좋아요. 어때요?\" 꺾쇠 안은 이 대화의 말로 바꾸고 꺾쇠는 쓰지 않는다");
            }
        }
        add.accept("배우가 방금 한 말", actorText == null ? null : actorText.replaceAll("\\s+", " "));
        // SOMA-969: 정리 뒤 「잘 모르겠어요」를 닫지 않고 받을 때, 같은 제안을 되풀이하지 않고 하는 방법을 준다(11/1 재생: 같은 제안만 두 번 나왔다).
        if (classified.kind() == PracticeLoopRouter.Kind.METHOD && before.lastDoing().startsWith(PracticeLoopRouter.WRAP_UP)
                && CoachHelpIntent.isUnsure(actorText == null ? "" : actorText)) {
            lines.add("배우가 방금 정리를 듣고 잘 모르겠다고 했다. 이 줄이 할 일의 모양보다 먼저다. 정리의 제안을 같은 말로 되풀이하지 않는다. "
                    + "그 제안을 혼자 찍을 때 실제로 어떻게 하는지 방법 하나를 구체적으로 준다(예: \"렌즈 바로 옆에 그 사람 얼굴이 있다고 정해 두고, "
                    + "대사 끝마다 그 얼굴이 굳는지 풀리는지 떠올리며 다음 말로 가요\"). 질문하지 않는다");
        }
        if (classified.kind() == PracticeLoopRouter.Kind.METHOD && PracticeLoopRouter.GAP.equals(doing)) {
            lines.add("배우가 방법을 물었다. 방법을 말하기 전에, 무엇을 고쳐야 하는지부터 이번 단계로 보여 준다. 다음 질문에서 배우가 방법을 함께 찾는다");
        }
        switch (classified.respond()) {
            case "evaluation" -> lines.add("배우가 답하면서 코치의 판단도 물었다. 첫 문장에서 판단을 먼저 분명히 말하고(괜찮아요 / 조금 어색해요 / 아쉬워요), 이유는 근본 문제에 비춰 짧게 댄 뒤 이번 단계를 한다");
            case "question" -> lines.add("배우가 답하면서 물은 것이 있다. 첫 문장에서 쉬운 말로 바로 답하고, 이어서 이번 단계를 한다");
            case PracticeLoopRouter.WHY -> lines.add("배우가 코치가 왜 그렇게 봤는지, 어디서 그렇게 보였는지 근거를 물었다. 이번 할 일의 모양보다 이 줄이 먼저다. "
                    + "첫 문장은 영상의 어느 대사(대사가 확인 안 됐으면 어느 동작)에서 무엇이 보이거나 들려서 그렇게 봤는지다. 둘째 문장은 그게 이 장면에서 왜 걸리는지다. "
                    + "배우가 \"왜 내 방식은 안 돼요?\"라고 물었으면 배우 방식이 되는지 안 되는지를 먼저 분명히 말하고 이유를 댄다. 근거가 약하면 그렇다고 인정한다. "
                    + "다음 테이크 제안(\"~해 봐도 좋아요\")이나 질문으로 근거를 대신하지 않는다. 같은 근거를 이미 말했으면 다른 대사로 말한다");
            case "method" -> lines.add("배우가 답하면서 방법도 물었다. 방법은 이번 단계에서 배우와 함께 찾는다. 짧게 받고 이번 단계를 한다");
            default -> { }
        }
        if (PracticeLoopRouter.WRAP_UP.equals(doing) && !known.containsKey("찾은 대안")) {
            lines.add("배우가 찾은 대안: 아직 없음. \"맞아요, 그거예요\"로 인정하지 말고, 근본 문제를 푸는 길 4단계와 배우의 첫 답을 살리는 행동 하나를 코치가 제안한다");
        }
        // 2026-10-21 재생: "다른 피드백은", "또 다른건", "다른검"에 같은 피드백이 글자 그대로 세 번 나갔다.
        if (PracticeLoopRouter.POINT_OUT.equals(doing) && asksForAnother(actorText)) {
            lines.add("배우가 앞에서 들은 것 말고 다른 피드백을 달라고 했다. 이 줄이 할 일의 모양보다 먼저다. 앞에서 코치가 짚은 대사·잘 된 곳·아쉬운 곳·제안은 다시 쓰지 않고, "
                    + "이 영상의 다른 대사에서 새로 고른다. 새로 말할 만한 곳이 없으면 앞에서 말한 것이 가장 크다고 솔직히 짧게 말한다");
        }
        if (PracticeLoopRouter.WRAP_UP.equals(doing) && before.lastDoing().startsWith(PracticeLoopRouter.LET_GO)) {
            lines.add("배우가 앞의 정리를 아니라고 하고 자기 해석을 말했다. 이 줄이 위 줄들보다 먼저다. 정리는 배우가 방금 한 말을 배우 낱말 그대로 다음 테이크에 할 일 하나로 잇는다. "
                    + "코치가 새 해석·감정·이유를 보태지 않고, 앞에서 배우가 아니라고 한 해석으로 돌아가지 않는다");
        }
        return lines;
    }

    /** 배우의 말 종류. 매번 분류만 하는 AI(영상 없음)에게 묻는다. 실패하면 보통 답으로 이어간다. */
    private PracticeLoopRouter.Classified classify(CoachSessionSnapshot session, String actorText, UUID operationId) {
        var transcript = new ArrayList<DirectVideoModel.Message>();
        // 이 세션의 대화 전체를 준다. 첫 비추기부터 봐야 정정·반박·선택 설명을 가릴 수 있다(상한 24턴이라 길지 않다).
        for (var turn : session.turns()) {
            transcript.add(new DirectVideoModel.Message(turn.byCoach() ? "model" : "user", turn.text()));
        }
        transcript.add(new DirectVideoModel.Message("user", actorText));
        // 켜면 마지막 몇 개 메시지만 보낸다(이번 배우 말 포함).
        int history = models.classifyHistory();
        if (history > 0 && transcript.size() > history) {
            transcript.subList(0, transcript.size() - history).clear();
        }
        DirectVideoModel classifyModel = models.classifier() == null ? model : models.classifier();
        Instant started = Instant.now();
        String output = "";
        String error = null;
        ReplyTrace usage = new ReplyTrace(false);
        try {
            output = usage.run(() -> classifyModel.classify(List.copyOf(transcript), DirectVideoPrompts.practiceLoopClassifier(),
                    PracticeLoopRouter.SIGNALS));
            return DirectVideoPracticeLoop.classified(output);
        } catch (RuntimeException failure) {
            error = failure.getClass().getSimpleName();
            if (Thread.currentThread().isInterrupted()) throw failure;
            failures.report(failure, FailureKind.EXTERNAL, new FailureContext("DirectVideoCoach.classify", operationId));
            return new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, false, "fallback");
        } finally {
            telemetry.record(new LlmCall(LlmStep.COACH_ROUTE, session.practiceSessionId(), session.userId(), classifyModel.model(),
                    CoachPrompt.withoutActorName(DirectVideoPrompts.practiceLoopClassifier() + "\n" + transcript, session.actorProfile()),
                    output == null ? "" : CoachPrompt.withoutActorName(output, session.actorProfile()),
                    usage.tokens(classifyModel.model()), started, Duration.between(started, Instant.now()), error,
                    LlmCall.metadata("transport", "gemini_text_routing", "route", "practice_loop_classify"))
                    .withPrompt(new LlmPrompt("coach.practice-loop.classify", DirectVideoPrompts.practiceLoopClassifier())));
        }
    }

    /**
     * 코치 AI 없이 닫을 때의 정해진 두 문장. 영상 없이 말로 한 코칭({@code talk}, SOMA-745)은 올릴 테이크가 없어
     * "새 테이크를 올리면" 대신 다음 대화를 말한다. 한국어가 아니면 영어.
     */
    static String fixedClosing(Locale language, boolean talk, boolean listen) {
        // 리딩 녹음 코칭(SOMA-791): 다음은 영상으로 이어 간다.
        if (!listen) return fixedClosing(language, talk);
        return language == null || "ko".equals(language.getLanguage()) ? "오늘은 여기까지 해요. 그 한 줄을 영상으로 올리면 이어서 더 깊게 볼게요."
                : "That's it for today. Upload that line as a video and we'll go deeper.";
    }

    static String fixedClosing(Locale language, boolean talk) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        if (talk) return korean ? "오늘은 여기까지 해요. 다음에 또 이야기해요." : "That's it for today. Let's talk again next time.";
        return korean ? "오늘은 여기까지 해요. 새 테이크를 올리면 이어서 해요."
                : "That's it for today. Upload a new take and we'll pick up from here.";
    }

    /** 얼굴 가리기: 내려받은 원본을 가린 사본으로 바꾼다. 얼굴이 없으면 원본을 그대로 돌려준다. 그 밖에 만들 수 없으면 던진다(원본으로 돌아가지 않는다). */
    private Path masked(Path original) {
        boolean keepOriginal = false;
        try {
            if (!faceMosaic.available()) throw new IllegalStateException("face mosaic is unavailable");
            return faceMosaic.render(original);
        } catch (FaceMosaicRenderer.NoFaceFound none) {
            // 얼굴이 한 번도 안 잡히면 가릴 얼굴이 없는 영상으로 보고 원본을 그대로 쓴다(10/23 결정).
            keepOriginal = true;
            return original;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("face mosaic interrupted", interrupted);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("face mosaic failed", failure);
        } finally {
            try {
                if (!keepOriginal) Files.deleteIfExists(original);
            } catch (java.io.IOException ignored) {
                // 남은 임시 파일은 기동마다 임시 폴더 정리에 맡긴다.
            }
        }
    }

    static final String PRO_MEMORY = "pro_memory";

    /**
     * Pro 지난 연습 기억 칸(SOMA-900). 첫 응답에서 한 번만 정해 상태에 남기고, 둘째 응답부터는 상태의 것을 그대로 쓴다 —
     * 대화 도중 구독이 바뀌거나 새 노트가 생겨도 같은 대화의 코치가 흔들리지 않는다. 배포 전에 시작한 대화는 칸이 없다.
     * 읽기에 실패하면 칸 없이 간다(코칭은 이어 간다).
     */
    private String proMemoryBlock(CoachSessionSnapshot session, TurnPro turnPro, ObjectNode state) {
        JsonNode stored = state.path(PRO_MEMORY);
        if (stored.isObject()) return LenientJson.asText(stored.path("block"), "");
        if (!session.turns().isEmpty()) return "";
        ObjectNode memory = state.putObject(PRO_MEMORY);
        boolean pro = turnPro.pro();
        memory.put("pro", pro);
        String block = "";
        if (pro) {
            try {
                var pasts = proMemory == null ? List.<CoachProMemory.Past>of()
                        : proMemory.recent(session.userId(), session.practiceSessionId(), CoachProMemory.LIMIT);
                block = CoachProMemory.block(pasts);
                memory.put("pasts", pasts.size());
            } catch (RuntimeException failure) {
                failures.report(failure, FailureKind.UNEXPECTED,
                        new FailureContext("DirectVideoCoach.proMemory", session.practiceSessionId()));
            }
        }
        memory.put("block", block);
        return block;
    }

    /** 1층 배정. 저장된 값이 있으면 그대로, 없으면 연습 id 로 정한다. */
    private String layerOneArm(CoachSessionSnapshot session, TurnPro pro) {
        JsonNode stored = session.coachingState() == null ? null : session.coachingState().path(LAYER1).path("arm");
        if (stored != null && stored.isString() && !LenientJson.asText(stored).isEmpty()) return LenientJson.asText(stored);
        return layerOne.arm(session.practiceSessionId(), pro::pro);
    }

    /** 1층 칸. 상태에 있으면 그것, 없으면 끝난 결과를 가져와 상태에 남긴다. 배정·기다림·사용 여부도 상태에 적는다. */
    private String layerOneBlock(CoachSessionSnapshot session, ObjectNode state, String arm) {
        ObjectNode layer = state.path(LAYER1).isObject() ? (ObjectNode) state.path(LAYER1) : state.putObject(LAYER1);
        layer.put("arm", arm);
        if (!CoachLayerOne.on(arm)) return "";
        String block = LenientJson.asText(layer.path("block"), "");
        if (block.isEmpty()) {
            try {
                block = layerOne.ready(session.practiceSessionId());
            } catch (RuntimeException failure) {
                block = "";
            }
            if (!block.isEmpty()) {
                layer.put("block", block);
                layer.put("from_turn", session.turns().size());
            } else {
                layer.put("pending_turns", LenientJson.asInt(layer.path("pending_turns"), 0) + 1);
            }
        }
        return block.isEmpty() ? "" : block.strip() + "\n\n";
    }

    /** 이번 답을 담을 다음 대화 상태. revision 을 하나 올린다. */
    static ObjectNode nextState(CoachSessionSnapshot session) {
        ObjectNode state = session.coachingState() == null ? StructuredJson.MAPPER.createObjectNode().put("revision", 0)
                : ((ObjectNode) session.coachingState()).deepCopy();
        if (LenientJson.asLong(state.path("revision")) != session.stateRevision()) {
            throw new IllegalArgumentException("stored revision mismatch");
        }
        state.put("revision", session.stateRevision() + 1);
        return state;
    }
}
