import Feather from '@expo/vector-icons/Feather';
import { useNavigation, usePreventRemove } from 'expo-router/react-navigation';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { File } from 'expo-file-system';
import { useEffect, useEffectEvent, useReducer, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type ScrollViewInstance, type TextInputInstance } from 'react-native';

import * as DocumentPicker from 'expo-document-picker';

import { runTask } from '@/lib/run-task';
import { useLatestRef } from '@/hooks/use-latest-ref';
import { InviteLine } from '@/components/invite-card';
import { KeyboardLift } from '@/components/keyboard-lift';
import { palette } from '@/constants/palette';
import { Image } from 'expo-image';
import { Button, PrimaryButton, TextButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { DialogButtons, DialogCard, DialogModal, useAfterDialog } from '@/components/ui/dialog';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { ReadingStatus } from '@/components/ui/reading-status';
import { SelectCard } from '@/components/ui/select-card';
import { TextField } from '@/components/ui/text-field';
import { UnderlineTabs } from '@/components/ui/underline-tabs';
import { isSplitFailure } from '@/lib/reading/redesign-748';
import { radius, space, type } from '@/constants/tokens';
import { discardDeviceFiles, trackTemporaryDeviceFile } from '@/lib/account-files';
import { api } from '@/lib/api';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import {
  importAlert,
  retryFlags,
  runScriptImport,
  TITLE_MAX,
  uploadScriptFile,
  type ImportFlags,
  type ImportInput,
  type ImportStop,
  type PickedScriptFile,
  type ScriptImportDeps,
} from '@/lib/reading/script-import';
import {
  formatFileSize,
  initialScriptInput,
  pendingScript,
  scriptInputReducer,
  type ScriptTab,
} from '@/lib/reading/script-input';
import { deleteScript, listScripts, loadIntoCurrent } from '@/lib/reading/store';
import { isMonologue } from '@/lib/reading/monologue';
import { isGroupCharacter } from '@/lib/reading/session-plan';
import { MonologueNameDialog } from '@/components/monologue-name-dialog';
import { SamplePickerBody, useSamplePicker } from '@/components/reading/sample-picker';
import { newRequestId } from '@/lib/request-id';
import { useFirstReading } from '@/hooks/use-first-reading';
import { FIRST_READING_HREF } from '@/lib/reading/first-reading';
import { translate as t } from '@/lib/i18n';
import { logEvent } from '@/lib/analytics';

/**
 * 대본 넣기(R2, reading.script). 「파일로 넣기 | 글로 붙여넣기」 탭 하나를 골라 [다음]을 누르면 입력 화면 버튼에
 * 「확인하는 중…」을 보이고, 서버가 그 요청 안에서 나눠 저장하면 다음 화면으로 간다. 파일은 고르는 순간 서버에 올려 글자를 뽑게 한다(R2.2).
 */
/** pen R2 「대본 읽는 액티」·「예시 대본 카드」 그림. */
const HERO_ACTY = require('@/assets/images/reading/acty-reading-hero.png');

const PICKER_TYPES = [
  'text/plain',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  'application/pdf',
  'application/x-hwp',
  'application/haansofthwp',
  'application/vnd.hancom.hwp',
  'application/vnd.hancom.hwpx',
  'application/hwp+zip',
  // iOS 는 hwp·hwpx 형식을 모르면(한컴 앱이 없으면) 위 MIME 을 버리고, 안드로이드 파일 앱은 hwp 를 이 값으로 알린다.
  // 그래서 이 값으로 아무 파일이나 고르게 두고, 받지 않는 확장자는 서버가 거른다(R2.4).
  'application/octet-stream',
];

const DEPS: ScriptImportDeps = {
  import: {
    start: (body) => api.importScript(body),
    get: (id) => api.getScriptImport(id),
    now: () => Date.now(),
    sleep: (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  },
  upload: {
    create: (body) => api.createScriptUpload(body),
    put: async (url, uri, contentType) => {
      const upload = await api.startUploadToUrl(url, uri, contentType).result;
      if (upload.kind !== 'uploaded') throw new Error('cancelled');
    },
    complete: (id) => api.completeScriptUpload(id),
  },
  newRequestId,
};

type Resume = { kind: 'import'; input: ImportInput; flags: ImportFlags } | { kind: 'upload'; file: PickedScriptFile };

/** R2 위 팝업 하나. iOS 는 닫히는 모달 위에 새 모달을 띄우지 못해 모든 장을 한 모달에 그린다. */
type Popup =
  /**
   * 나누기를 기다리는 동안. 입력 화면에 남아 버튼이 「확인하는 중…」이다. 팝업에서 다시 보냈으면 keepModal 로 모달을 연 채
   * 둔다 — iOS 는 닫히는 모달을 곧바로 다시 띄우지 못하는데, 이 확인은 0.1초쯤이라 다음 팝업이 닫힘 애니메이션과 겹친다.
   */
  | { kind: 'checking'; keepModal: boolean }
  | { kind: 'alert'; title: string; message: string } // R2.4·R2.12·R2.13·R2.15
  /** pen 「대본을 못 나눴어요」 — 화면 전체로 보이고 [다시 시도]·[직접 붙여 넣기]를 준다. */
  | { kind: 'failed'; message: string; resume: Resume }
  /** flags 는 [새로 넣기]·[그래도 나누기]가 다시 보낼 때 붙일 것이다. */
  | { kind: 'duplicate'; title: string; input: ImportInput; flags: ImportFlags } // R2.7
  | { kind: 'not_script'; input: ImportInput; flags: ImportFlags } // R2.8
  /** pen WLdNc 「무료는 대본 3개까지 보관해요」(SOMA-818) — 서버가 403 free_script_limit 을 줄 때만. */
  | { kind: 'free_limit'; resume: Resume; busy: boolean }
  /** 보관한 대본이 둘 이상이면 지울 대본을 먼저 고른다(무료 3개). */
  | { kind: 'free_pick'; resume: Resume; scripts: { id: string; title: string }[] }
  /** pen K7q5Vk 「지금 대본과 바꾸기」 확인 — 지우면 그 대본의 연습 기록도 함께 지워진다. */
  | { kind: 'free_replace'; resume: Resume; scriptId: string; title: string; busy: boolean };

export default function ReadingNew() {
  const router = useRouter();
  // 예시 대본 고르기(components/reading/sample-picker)에서 오면 그 예시를 채운 채 연다.
  // 연습 탭 「대사 익히기」에서 대본 없이 오면(start=sample) 예시 대본 고르기를 펼친 채 연다(SOMA-1269).
  const { sample = '', pick, start } = useLocalSearchParams<{ sample?: string; pick?: string; start?: string }>();
  // 첫 리딩(리딩을 한 번도 끝내지 않은 계정)이면 나눈 뒤 목소리·대본 상세를 건너뛰고 배역 고르기로 간다(10/29). 확인 전이면 기존 흐름.
  const firstReadingRef = useLatestRef(useFirstReading());
  const [input, dispatch] = useReducer(scriptInputReducer, sample, initialScriptInput);
  const [popup, setPopup] = useState<Popup | null>(null);
  const [naming, setNaming] = useState<{ scriptId: string; characterId: string } | null>(null);
  // 붙여넣은 대본 나가기 확인(11/2 QA) — 물어본 이동과, 떠나도 된다는 표시.
  const navigation = useNavigation();
  const [leaveAsk, setLeaveAsk] = useState<Parameters<typeof navigation.dispatch>[0] | null>(null);
  const [leaveOk, setLeaveOk] = useState(false);
  const title = input.title[input.tab];
  const pending = pendingScript(input);
  // 화면을 떠나면 묻기를 멈추고, 떠난 뒤에 끝난 나누기가 다른 화면에서 router.replace 하지 않게 한다.
  const life = useRef<AbortController | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    life.current = controller;
    return () => controller.abort();
  }, []);

  // 고른 파일의 복사본은 다시 올릴 수 있어(script_upload_used) 이 화면에 있는 동안 두고, 떠날 때 지운다. 앱이 꺼지면 다음에 켤 때 지운다.
  const pickedFiles = useRef<string[]>([]);
  useEffect(() => {
    const picked = pickedFiles.current;
    return () => void discardDeviceFiles(picked);
  }, []);

  const failWith = (error: unknown) =>
    setPopup({ kind: 'alert', title: t('reading.importFailTitle'), message: scriptErrorMessage(error) });
  const failToOpen = () => setPopup({ kind: 'alert', title: t('reading.openFailTitle'), message: t('errors.network') });

  const showStop = async (stop: ImportStop, resume: Resume) => {
    const alert = importAlert(stop);
    if (alert && isSplitFailure(stop)) return setPopup({ kind: 'failed', message: alert.message, resume });
    if (alert) return setPopup({ kind: 'alert', ...alert });
    if (stop.kind === 'free_limit') return setPopup({ kind: 'free_limit', resume, busy: false });
    if (resume.kind !== 'import') return setPopup(null);
    const flags = { ...resume.flags, ...retryFlags(stop) };
    if (stop.kind === 'not_script') return setPopup({ kind: 'not_script', input: resume.input, flags });
    if (stop.kind === 'duplicate') {
      const existing = await loadIntoCurrent(stop.scriptId);
      if (!existing) return failToOpen();
      setPopup({ kind: 'duplicate', title: existing.title, input: resume.input, flags });
    }
  };

  // 「대본 하나 지우고 넣기」 — 보관 중인 대본(무료는 3개까지)을 읽는다. 하나면 바로 확인을 묻고, 둘 이상이면 지울 대본을 고르게 한다.
  const askReplace = async (resume: Resume) => {
    setPopup({ kind: 'free_limit', resume, busy: true });
    try {
      const scripts = (await listScripts()).scripts.map(({ id, title }) => ({ id, title }));
      if (scripts.length === 0) return setPopup(null);
      if (scripts.length === 1) return setPopup({ kind: 'free_replace', resume, scriptId: scripts[0].id, title: scripts[0].title, busy: false });
      setPopup({ kind: 'free_pick', resume, scripts });
    } catch (error) {
      failWith(error);
    }
  };

  // 지우고 새 대본 넣기 — 지운 뒤 같은 입력으로 다시 나눈다.
  const replaceAndRetry = async (popup: { resume: Resume; scriptId: string; title: string }) => {
    setPopup({ kind: 'free_replace', ...popup, busy: true });
    try {
      await deleteScript(popup.scriptId);
    } catch (error) {
      return setPopup({ kind: 'alert', title: t('reading.deleteFailTitle'), message: scriptErrorMessage(error) });
    }
    if (popup.resume.kind === 'import') return void split(popup.resume.input, popup.resume.flags);
    setPopup(null);
  };

  const split = async (next: ImportInput, flags: ImportFlags) => {
    const signal = life.current?.signal;
    // 「대본을 못 나눴어요」는 모달 없이 전체 화면이라 거기서 다시 시도하면 열어 둘 모달이 없다.
    setPopup((prev) => ({ kind: 'checking', keepModal: !!prev && prev.kind !== 'failed' }));
    let input = next;
    const result = await runScriptImport(
      next,
      flags,
      DEPS,
      (uploadId) => {
        if (next.kind === 'file') input = { ...next, uploadId };
        dispatch({ type: 'fileUploaded', uploadId });
      },
      signal,
    );
    if (result.kind === 'cancelled' || signal?.aborted) return;
    if (result.kind === 'file_unreadable' || result.kind === 'file_too_large') dispatch({ type: 'fileFailed' });
    if (result.kind !== 'saved') return showStop(result, { kind: 'import', input, flags });
    const saved = await loadIntoCurrent(result.scriptId);
    if (signal?.aborted) return;
    if (!saved) return failToOpen();
    setLeaveOk(true); // 대본이 저장됐다 — 이제 떠나도 사라질 게 없다.
    setPopup(null);
    // 이름 없는 독백은 누구의 대사인지 이름부터 받는다(SOMA-597). 닫으면 대본 상세로.
    const solo = saved.characters.filter((c) => !isGroupCharacter(c));
    if (isMonologue(saved.characters) && solo[0].unnamed) return setNaming({ scriptId: saved.id, characterId: solo[0].id });
    if (firstReadingRef.current) return router.replace(FIRST_READING_HREF);
    // 나눈 뒤 목소리 정하기(2단계)를 거친다. 목소리는 자동으로 골라 둔 채 열리고, 저장하면 목소리 화면이
    // 대본 상세로 넘긴다.
    router.replace({ pathname: '/reading/roles', params: { from: 'new' } });
  };

  /** 올리고 읽힌 파일이면 [다음]이 보낼 입력을 돌려준다. 실패·읽기 자리 없음은 팝업을 띄우고 null. */
  const upload = async (file: PickedScriptFile): Promise<ImportInput | null> => {
    dispatch({ type: 'fileReading', file });
    const result = await uploadScriptFile(file, DEPS.upload);
    if (result.kind === 'uploaded') {
      dispatch({ type: 'fileUploaded', uploadId: result.uploadId });
      return { kind: 'file', file, uploadId: result.uploadId };
    }
    if (result.kind === 'unread') {
      dispatch({ type: 'fileUploaded', uploadId: result.uploadId });
      await showStop({ kind: 'busy' }, { kind: 'upload', file });
      return null;
    }
    dispatch({ type: 'fileFailed' });
    await showStop(result, { kind: 'upload', file });
    return null;
  };

  const onPickFile = async () => {
    await runTask(
      async () => {
        const res = await DocumentPicker.getDocumentAsync({ type: PICKER_TYPES, copyToCacheDirectory: true });
        if (res.canceled || !res.assets?.[0]) return;
        const a = res.assets[0];
        pickedFiles.current.push(a.uri);
        void trackTemporaryDeviceFile(a.uri);
        await upload({ uri: a.uri, name: a.name, size: a.size ?? new File(a.uri).size });
      },
      (error) => {
        dispatch({ type: 'fileFailed' });
        failWith(error);
      },
    );
  };

  // 리딩 탭 첫 화면의 「내 대본 올리기」로 왔으면 같은 고르기를 한 번 더 보이지 않고 바로 파일 고르기 창을 연다(10/29).
  const pickedOnOpen = useRef(false);
  const pickFileOnOpen = useEffectEvent(onPickFile);
  useEffect(() => {
    if (pick !== 'file' || pickedOnOpen.current) return;
    pickedOnOpen.current = true;
    void pickFileOnOpen();
  }, [pick]);

  const retryFailed = async (resume: Resume) => {
    if (resume.kind === 'import') return split(resume.input, resume.flags);
    setPopup(null);
    const next = await upload(resume.file);
    if (next) await split(next, { title: input.title.file });
  };

  // 세 번째 선택지 「대본 같이 만들기」(10/25) — 화면을 넘기지 않고 아래에 「예시 대본 고르기 · 새 대본 만들기」를 펼친다.
  // 예시 대본은 그 아래에서 바로 고르고, 새 대본 만들기는 「다음」으로 대본 만들기(감정 고르기)로 간다.
  const [makeOpen, setMakeOpen] = useState(start === 'sample');
  const [makeChoice, setMakeChoice] = useState<'sample' | 'make' | null>(start === 'sample' ? 'sample' : null);
  const picker = useSamplePicker({
    onNeedName: setNaming,
    // 서버 예시를 못 받았을 때의 내장 예시 — 그 글을 글 붙여넣기 칸에 채워 기존 저장 흐름을 탄다.
    onLocal: (id) => {
      setMakeOpen(false);
      dispatch({ type: 'sample', id });
    },
  });
  const setTab = (tab: ScriptTab) => {
    setMakeOpen(false);
    dispatch({ type: 'tab', tab });
  };
  // 글 붙여넣기 칸이 비었을 때만 「다음」을 막지 않는다(SOMA-1057). 누르면 넘어가지 않고 칸 아래에 이유 한 줄을 보이고 칸으로 옮긴다.
  // 채우면 줄은 바로 사라진다. 고르는 곳(같이 만들기 카드·파일 없음)과 파일을 읽는 동안은 버튼을 회색으로 막는다(11/9 결정).
  const pasteEmpty = !makeOpen && input.tab === 'paste' && !pending && input.file.kind !== 'reading';
  const [pasteBlocked, setPasteBlocked] = useState(0);
  useEffect(() => setPasteBlocked(0), [pasteEmpty]);
  const scrollRef = useRef<ScrollViewInstance>(null);
  const pasteRef = useRef<TextInputInstance>(null);
  // 「다음」을 빠르게 두 번 눌러도 대본을 한 번만 나눈다.
  const splitLock = useRef(false);
  const checking = popup?.kind === 'checking';
  // 무료 대본 한도 팝업이 몇 번 떴고 무엇을 골랐는지 남긴다(11/27). 지울 대본을 읽는 동안(busy) 다시 그려져도 한 번만 센다.
  const freeLimitOpen = popup?.kind === 'free_limit';
  const freeLimitActed = useRef(false);
  useEffect(() => {
    if (!freeLimitOpen) return;
    freeLimitActed.current = false;
    logEvent('free_limit_shown', { kind: 'script', from: 'reading_new' });
  }, [freeLimitOpen]);
  const freeLimitAction = (action: 'pro' | 'replace' | 'close' | 'invite') => {
    if (freeLimitActed.current) return;
    freeLimitActed.current = true;
    logEvent('free_limit_action', { kind: 'script', action });
  };
  const invite = useAfterDialog(() => setPopup(null));
  // 파일을 올리는 중에는 떠나지 못하게 한다 — 나가면 올리던 파일이 버려진다(SOMA-664).
  // 머리 뒤로 버튼·안드로이드 뒤로 키는 막고, iOS 밀어서 나가기는 끈다.
  const working = input.file.kind === 'reading';
  // 붙여넣던 대본이 있으면 나가기 전에 묻는다 — 뒤로 한 번에 다 사라졌다(11/2 QA). 나누기를 시작한 뒤에는 묻지 않는다.
  const pasteDirty = !leaveOk && !makeOpen && naming === null && input.paste.text.trim().length > 0 && popup === null;
  // 실패 화면은 팝업이라 화면 머리 뒤로·안드로이드 뒤로·iOS 밀기 모두 나가지 않고 입력 화면으로 돌아간다.
  const failed = popup?.kind === 'failed';
  usePreventRemove(working || pasteDirty || failed, ({ data }) => {
    if (working) return;
    if (failed) {
      setPopup(null);
      return;
    }
    setLeaveAsk(data.action);
  });
  useEffect(() => {
    if (leaveOk && leaveAsk) {
      navigation.dispatch(leaveAsk);
      setLeaveAsk(null);
    }
  }, [leaveOk, leaveAsk, navigation]);

  if (popup?.kind === 'failed') {
    return (
      <>
      <Stack.Screen options={{ gestureEnabled: !failed }} />
      <ReadingStatus
        title={t('reading.splitFailTitle')}
        body={popup.message}
        primary={{ label: t('reading.splitRetry'), onPress: () => void retryFailed(popup.resume) }}
        secondary={{
          label: t('reading.splitPasteInstead'),
          onPress: () => {
            setPopup(null);
            setTab('paste');
          },
        }}
      />
      </>
    );
  }

  const file = input.file;
  return (
    <KeyboardLift style={styles.root}>
      <Stack.Screen options={{ gestureEnabled: !(working || pasteDirty) }} />
      {/* 확인 중에 탭·파일을 바꾸면 보낸 입력과 어긋난다. */}
      <ScrollView ref={scrollRef} style={styles.scroll} contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled" pointerEvents={checking ? 'none' : 'auto'}>
        <View style={styles.hero}>
          <Image source={HERO_ACTY} style={styles.heroActy} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
          <View style={styles.heroText}>
            <Text style={styles.title}>{t('reading.newHeading')}</Text>
            <Text style={styles.heroSub}>{t('reading.newSub')}</Text>
          </View>
        </View>

        {/* 「사진」 탭(사진으로 대본 넣기)은 서버에 사진 출처가 없어 숨긴다(SOMA-748). */}
        {/* 세 번째 선택지 — 대본이 없으면 같이 만들기. 예시 대본도 여기서 고른다(10/25). */}
        <UnderlineTabs
          tabs={[
            { key: 'file', label: t('reading.tabFile') },
            { key: 'paste', label: t('reading.tabPaste') },
            { key: 'make', label: t('reading.tabCocreate') },
          ]}
          value={makeOpen ? 'make' : input.tab}
          onChange={(next) => (next === 'make' ? setMakeOpen(true) : setTab(next))}
        />

        {makeOpen && (
          <View style={styles.makeArea}>
            {(['sample', 'make'] as const).map((key) => (
              <SelectCard
                key={key}
                title={t(key === 'sample' ? 'scriptCocreate.startSample' : 'scriptCocreate.startMake')}
                sub={t(key === 'sample' ? 'scriptCocreate.startSampleSub' : 'scriptCocreate.startMakeSub')}
                selected={makeChoice === key}
                phLabel={`reading_new_make_${key}`}
                onPress={() => setMakeChoice(key)}
              />
            ))}
            {makeChoice === 'sample' && <SamplePickerBody list={picker.list} entry={picker.entry} pick={picker.pick} inline />}
          </View>
        )}

        {!makeOpen && input.tab === 'file' && file.kind === 'empty' && (
          <Pressable style={({ pressed }) => [styles.dropzone, pressed && styles.pressed]} onPress={onPickFile} accessibilityRole="button" accessibilityLabel={t('reading.attachPick')}>
            <View style={styles.uploadCircle}>
              <Feather name="upload" size={22} color={palette.blue} />
            </View>
            <Text style={styles.dropTitle}>{t('reading.attach')}</Text>
            <Text style={styles.dropSub}>{t('reading.attachHint')}</Text>
            <View style={styles.pickButton}>
              <Text style={styles.pickLabel}>{t('reading.attachPick')}</Text>
            </View>
          </Pressable>
        )}

        {!makeOpen && input.tab === 'file' && file.kind !== 'empty' && (
          <View style={styles.fileCard}>
            <View style={styles.fileIcon}>
              {/* 읽는 중에도 스피너 없이 파일 아이콘 — 아래 줄의 「읽는 중」 문구가 상태를 알린다(UX 가이드 4절). */}
              <Feather name="file-text" size={22} color={palette.blue} />
            </View>
            <View style={styles.fileText}>
              <Text style={styles.fileName} numberOfLines={1}>{file.file.name}</Text>
              <Text style={styles.fileMeta}>
                {file.kind === 'reading' ? `${t('reading.attachReading')} · ${formatFileSize(file.file.size)}` : formatFileSize(file.file.size)}
              </Text>
            </View>
            {file.kind === 'ready' && <Button variant="secondary" size="sm" label={t('reading.replaceFile')} onPress={onPickFile} phLabel="reading_new_replace_file" />}
          </View>
        )}

        {!makeOpen && (input.tab === 'paste' || file.kind === 'ready') && (
          <View style={styles.titleField}>
            <TextField
            charset="loose"
              label={t('reading.newTitleLabel')}
              value={title}
              onChangeText={(next) => dispatch({ type: 'title', title: next })}
              placeholder={t('reading.newTitlePlaceholder')}
              maxLength={TITLE_MAX}
              returnKeyType="done"
            />
            {input.tab === 'file' && <Text style={styles.titleHint}>{t('reading.newTitleFromFile')}</Text>}
          </View>
        )}

        {!makeOpen && input.tab === 'paste' && (
          <TextField
            ref={pasteRef}
            charset="loose"
            label={t('reading.pasteLabel')}
            style={styles.textArea}
            value={input.paste.text}
            onChangeText={(text) => dispatch({ type: 'paste', text })}
            multiline
            placeholder={t('reading.pastePlaceholder')}
            textAlignVertical="top"
          />
        )}
        {pasteEmpty && pasteBlocked > 0 && (
          // 누를 때마다 새로 그려(key) 빠진 칸이 있는 아래까지 내린다.
          <View key={pasteBlocked} onLayout={() => scrollRef.current?.scrollToEnd({ animated: true })}>
            <InlineErrorLine message={t('reading.blockPaste')} />
          </View>
        )}
      </ScrollView>

      <CtaBar>
        {makeOpen ? (
          <PrimaryButton
            label={makeChoice === 'sample' ? t('reading.samplePickConfirm') : t('reading.next')}
            phLabel="reading_new_make_next"
            loading={makeChoice === 'sample' && picker.busy}
            loadingLabel={t('loadingText.preparing')}
            disabled={!makeChoice}
            onPress={() =>
              makeChoice === 'sample'
                ? picker.confirm()
                : router.push({ pathname: '/script-cocreate', params: { mode: 'reading', start: 'make' } })
            }
          />
        ) : (
          <PrimaryButton
            label={input.tab === 'file' && file.kind === 'reading' ? t('reading.attachReading') : t('reading.next')}
            onPress={() => {
              if (pasteEmpty) {
                setPasteBlocked((n) => n + 1);
                pasteRef.current?.focus();
                return;
              }
              if (!pending || splitLock.current) return;
              splitLock.current = true;
              void split(pending, { title }).finally(() => (splitLock.current = false));
            }}
            loading={checking}
            loadingLabel={t('loadingText.checking')}
            // 파일을 읽는 동안은 버튼 글자가 「읽는 중…」으로 이유를 말한다(SOMA-975).
            disabled={(!pending && !pasteEmpty) || (!!popup && !checking)}
          />
        )}
      </CtaBar>

      {picker.dialog}
      <MonologueNameDialog
        target={naming}
        onClose={() => {
          setNaming(null);
          router.replace(firstReadingRef.current ? FIRST_READING_HREF : '/reading/detail');
        }}
      />
      <DialogModal visible={!!leaveAsk && !leaveOk} onRequestClose={() => setLeaveAsk(null)}>
        <DialogCard title={t('reading.pasteLeaveTitle')} message={t('reading.pasteLeaveBody')}>
          <DialogButtons
            cancelLabel={t('reading.pasteLeaveStay')}
            onCancel={() => setLeaveAsk(null)}
            confirmLabel={t('reading.pasteLeaveGo')}
            destructive
            onConfirm={() => setLeaveOk(true)}
          />
        </DialogCard>
      </DialogModal>
      <DialogModal visible={!!popup && (popup.kind !== 'checking' || popup.keepModal)} onDismissed={invite.onDismissed} onRequestClose={() => {
          if (checking) return;
          if (popup?.kind === 'free_limit') freeLimitAction('close');
          setPopup(null);
        }}>
        {popup?.kind === 'alert' && (
          <DialogCard title={popup.title} message={popup.message}>
            <DialogButtons confirmLabel={t('common.confirm')} onConfirm={() => setPopup(null)} />
          </DialogCard>
        )}
        {popup?.kind === 'duplicate' && (
          <DialogCard title={t('reading.duplicateTitle')} message={t('reading.duplicateBody', { title: popup.title })}>
            <DialogButtons
              cancelLabel={t('reading.duplicateNew')}
              onCancel={() => void split(popup.input, popup.flags)}
              confirmLabel={t('reading.duplicateOpen')}
              onConfirm={() => {
                setPopup(null);
                router.replace('/reading/detail');
              }}
            />
          </DialogCard>
        )}
        {popup?.kind === 'free_limit' && (
          <DialogCard title={t('pro.scriptLimitTitle')} message={t('pro.scriptLimitBody')}>
            {/* 지울 대본 목록을 읽는 동안(busy)은 어느 버튼도 다시 받지 않는다. */}
            <DialogButtons
              cancelLabel={t('pro.scriptLimitReplace')}
              onCancel={() => {
                if (popup.busy) return;
                freeLimitAction('replace');
                void askReplace(popup.resume);
              }}
              confirmLabel={t('pro.scriptLimitPro')}
              onConfirm={() => {
                freeLimitAction('pro');
                setPopup(null);
                router.push({ pathname: '/pro', params: { from: 'script' } });
              }}
              confirmDisabled={popup.busy}
            />
            {/* 버튼 아래 가운데 친구 초대 한 줄(SOMA-1270). 누르면 확인창을 닫고 공유 시트를 연다. */}
            <InviteLine
              spot="script_limit"
              disabled={popup.busy}
              onShare={(share) => {
                freeLimitAction('invite');
                invite.closeThen(share);
              }}
            />
          </DialogCard>
        )}
        {popup?.kind === 'free_pick' && (
          <DialogCard title={t('pro.pickTitle')} message={t('pro.pickGuide')}>
            {/* 11/1 전에 넣은 대본은 3개를 넘을 수 있어 목록은 스크롤한다. */}
            <ScrollView style={styles.pickList}>
              {popup.scripts.map((script) => (
                <Pressable
                  ph-label="reading_new_script"
                  key={script.id}
                  style={({ pressed }) => [styles.pickRow, pressed && styles.pressed]}
                  accessibilityRole="button"
                  onPress={() => setPopup({ kind: 'free_replace', resume: popup.resume, scriptId: script.id, title: script.title, busy: false })}>
                  <Text style={styles.pickText} numberOfLines={1}>{script.title}</Text>
                </Pressable>
              ))}
            </ScrollView>
            <TextButton label={t('pro.replaceCancel')} onPress={() => setPopup(null)} />
          </DialogCard>
        )}
        {popup?.kind === 'free_replace' && (
          <DialogCard title={t('pro.replaceTitle', { title: popup.title })} message={t('pro.replaceBody')}>
            <DialogButtons
              cancelLabel={t('pro.replaceCancel')}
              onCancel={() => setPopup(null)}
              confirmLabel={t('pro.replaceConfirm')}
              onConfirm={() => void replaceAndRetry(popup)}
              busy={popup.busy}
              destructive
            />
          </DialogCard>
        )}
        {popup?.kind === 'not_script' && (
          <DialogCard title={t('reading.notScriptTitle')} message={t('reading.notScriptBody')}>
            <DialogButtons
              cancelLabel={t('reading.notScriptSplit')}
              onCancel={() => void split(popup.input, popup.flags)}
              confirmLabel={t('reading.notScriptRepick')}
              onConfirm={() => setPopup(null)}
            />
          </DialogCard>
        )}
      </DialogModal>
    </KeyboardLift>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  scroll: { flex: 1 },
  content: { flexGrow: 1, paddingHorizontal: space.gutter, paddingTop: space[5], paddingBottom: space[4], gap: space[4] },
  pressed: { opacity: 0.85 },
  hero: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  heroActy: { width: 128, height: 100 },
  heroText: { flex: 1, gap: space[2] },
  title: { ...type.title1, color: palette.text },
  heroSub: { ...type.body2, color: palette.textSub },
  makeArea: { gap: space[3] },
  dropzone: {
    alignItems: 'center',
    gap: space[2],
    padding: space[6],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.blue,
    backgroundColor: palette.bgSubtle,
  },
  uploadCircle: { width: 48, height: 48, borderRadius: radius.full, backgroundColor: palette.blueSoft, alignItems: 'center', justifyContent: 'center' },
  dropTitle: { ...type.body1Bold, color: palette.text },
  dropSub: { ...type.caption, color: palette.textMeta },
  pickButton: { height: 32, justifyContent: 'center', paddingHorizontal: space[3], borderRadius: radius.md, backgroundColor: palette.blueSoft },
  pickLabel: { ...type.body2Bold, color: palette.blueDeep },
  fileCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    padding: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bg,
  },
  fileIcon: { width: 40, height: 40, borderRadius: radius.md, backgroundColor: palette.blueSoft, alignItems: 'center', justifyContent: 'center' },
  fileText: { flex: 1, gap: space[1] },
  fileName: { ...type.body1Bold, color: palette.text },
  fileMeta: { ...type.caption, color: palette.textMeta },
  titleField: { gap: space[2] },
  titleHint: { ...type.caption, color: palette.textMeta },
  textArea: { minHeight: 240, paddingTop: space[3], paddingBottom: space[3] },
  pickList: { alignSelf: 'stretch', maxHeight: 264, marginTop: space[2] },
  pickRow: { minHeight: 44, justifyContent: 'center', paddingHorizontal: space[1] },
  pickText: { ...type.body1Bold, color: palette.text },
});
