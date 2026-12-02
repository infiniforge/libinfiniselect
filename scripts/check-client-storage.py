#!/usr/bin/env python3
"""Reject app/shared-viewer SAF bypasses; libinfiniselect owns Android document access."""
from pathlib import Path
import argparse,re,sys

SKIP={'.git','.gradle','.kotlin','build','libraries','dependencies','third_party','third-party','vendor','external','node_modules'}
BANNED=re.compile(r'\b(?:Intent\.)?ACTION_(?:OPEN_DOCUMENT_TREE|OPEN_DOCUMENT|CREATE_DOCUMENT|GET_CONTENT)\b|android\.intent\.action\.(?:OPEN_DOCUMENT_TREE|OPEN_DOCUMENT|CREATE_DOCUMENT|GET_CONTENT)|ActivityResultContracts\.(?:OpenDocumentTree|OpenDocument|OpenMultipleDocuments|CreateDocument|GetContent|GetMultipleContents)\b|\b(?:takePersistableUriPermission|releasePersistableUriPermission|persistedUriPermissions)\b|(?:com\.google\.android|com\.android)\.documentsui')
DOCUMENT_IMPORT=re.compile(r'^\s*import\s+android\.provider\.DocumentsContract\b')
DOCUMENT_CALL=re.compile(r'\bDocumentsContract\.(?:getDocumentId|getTreeDocumentId|buildDocumentUriUsingTree|findDocumentPath|getDocumentThumbnail|isTreeUri|createDocument|deleteDocument|renameDocument)\s*\(')

def check(root):
    import os
    problems=[]
    for base,dirs,files in os.walk(root):
        dirs[:]=[d for d in dirs if d not in SKIP]
        for name in files:
            p=Path(base)/name
            if p.suffix not in {'.kt','.java'}:continue
            parts=p.relative_to(root).parts
            if 'src' not in parts or any(x in parts for x in ['test','androidTest','testFixtures']):continue
            text=p.read_text(errors='replace')
            server=bool(re.search(r'(?:extends\s+DocumentsProvider|:\s*DocumentsProvider\s*\()',text))
            for n,line in enumerate(text.splitlines(),1):
                trimmed=line.lstrip()
                if trimmed.startswith(('//','*','/*')):continue
                if BANNED.search(line) or (not server and (DOCUMENT_CALL.search(line) or DOCUMENT_IMPORT.search(line))):
                    problems.append(f'{p.relative_to(root)}:{n}: {trimmed}')
    return problems

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('root',nargs='?',default='.')
    args=parser.parse_args();root=Path(args.root).resolve();problems=check(root)
    if problems:
        print('\n'.join(problems));print('Use libinfiniselect StorageAccess/DocumentAccess; do not implement a SAF fallback here.',file=sys.stderr)
        raise SystemExit(1)
    print(f'Storage boundary verified: {root.name}')
