"""Download official public snapshots into data/raw."""
import argparse
import concurrent.futures
import hashlib
import json
import re
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / "data" / "raw"
BASE = "https://www.data.go.kr"
FILES = {
    "apt.csv": 15101046, "models.csv": 15101047, "bus.csv": 15067528,
    "health.zip": 15051059, "shops.zip": 15083033, "lh_complex.csv": 15080989,
    "childcare.csv": 15128034,
}
STANDARDS = {"school.json": 15021148, "parks.json": 15012890}
METRO = "https://t-data.seoul.go.kr/dataprovide/download.do?id=10229"


def retrieve(url, **params):
    if params:
        url += ("&" if "?" in url else "?") + urlencode(params, doseq=True)
    request = Request(url, headers={"User-Agent": "MyHousingDataPoC/1.0", "X-Requested-With": "XMLHttpRequest"})
    with urlopen(request, timeout=60) as response:
        return response.read()


def portal_file(pk):
    detail = retrieve(f"{BASE}/data/{pk}/fileData.do").decode()
    match = re.search(r"fn_fileDataDown\('(\d+)', '([^']+)', '([^']*)','(\d+)'", detail)
    if not match:
        raise ValueError("포털 다운로드 경로가 변경되었습니다")
    keys = ["publicDataPk", "publicDataDetailPk", "atchFileId", "fileDetailSn"]
    metadata = json.loads(retrieve(
        BASE + "/tcs/dss/selectFileDataDownload.do", **dict(zip(keys, match.groups())), publicDataTyCode="PR0051"
    ))
    if metadata.get("status") is not True:
        raise ValueError("포털에서 다운로드를 승인하지 않았습니다")
    return retrieve(BASE + "/cmm/cmm/fileDownload.do", atchFileId=metadata["atchFileId"],
                    fileDetailSn=metadata["fileDetailSn"])


def standard(pk):
    header = json.loads(retrieve(BASE + "/download/columList.json", pk=pk, ext="CSV"))
    table = header["tableVO"]
    count = int(header["totalCount"])
    rows = []
    for page in range(1, (count + 9999) // 10000 + 1):
        rows.extend(json.loads(retrieve(
            BASE + "/download/standard.json", publicDataPk=pk, colNmList=table["colNmList"],
            totalCount=count, svcTableNm=table["svcTableNm"], perPage=10000, page=page,
        )))
    if len(rows) != count or not rows:
        raise ValueError(f"표준 데이터 행 수 불일치 ({len(rows)}/{count})")
    return json.dumps(rows, ensure_ascii=False).encode()


def download(name):
    if name in FILES:
        data = portal_file(FILES[name])
    elif name in STANDARDS:
        data = standard(STANDARDS[name])
    else:
        data = retrieve(METRO)
    if not data or data.lstrip().lower().startswith((b"<html", b"<!doctype", b"<?xml")):
        raise ValueError("다운로드 대상이 데이터 파일 형식이 아닙니다")
    if name.endswith(".zip") and not data.startswith(b"PK"):
        raise ValueError("유효한 ZIP 헤더가 없습니다")
    path = RAW / name
    temporary = path.with_suffix(path.suffix + ".part")
    temporary.write_bytes(data)
    temporary.replace(path)
    return {"file": name, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("files", nargs="*")
    args = parser.parse_args()
    names = list(dict.fromkeys(args.files or ["apt.csv", "models.csv", "school.json", "metro.csv"]))
    if set(names) - (FILES.keys() | STANDARDS.keys() | {"metro.csv"}):
        parser.error("알 수 없는 파일 이름입니다")
    RAW.mkdir(parents=True, exist_ok=True)
    failed = False
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        for name, job in [(name, pool.submit(download, name)) for name in names]:
            try:
                print(json.dumps(job.result()))
            except (OSError, ValueError, KeyError) as error:
                print(name, type(error).__name__, str(error))
                failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
