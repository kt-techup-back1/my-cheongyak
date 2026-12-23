import { resolve } from 'node:path';
import { findBuildProblems } from './build-problems.ts';

/** `npm run build`가 마지막에 실행합니다. 검사를 건너뛰는 분기가 없도록 실행 파일로만 씁니다. */
const dist = resolve(process.argv[2] ?? resolve(import.meta.dirname, '../dist'));
const problems = await findBuildProblems(dist);
if (problems.length) {
  console.error(problems.join('\n'));
  process.exitCode = 1;
} else {
  console.log('빌드 결과물 확인: Mock·기존 화면 파일 없음, 서버 치환 속성 유지');
}
