#!/data/data/com.termux/files/usr/bin/bash
set -e
echo "=== Installing INSTA HQ Real Backend (Termux) ==="
pkg update -y
pkg install -y python rust clang libjpeg-turbo zlib openssl
pip install --upgrade pip
pip install -r requirements.txt
echo "=== Ready! Start engine with: python server.py ==="
